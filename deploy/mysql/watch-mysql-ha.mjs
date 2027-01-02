import { execFile } from 'node:child_process';
import { mkdir, open, readFile, rename, rm, writeFile } from 'node:fs/promises';
import net from 'node:net';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';

const deploy = fileURLToPath(new URL('../', import.meta.url));
const stateDirectory = join(deploy, '.mysql-ha.local');
const compose = ['compose', '--env-file', join(deploy, '.env'), '-f', join(deploy, 'compose.mysql-ha.yml')];
const groups = [
  { schema: 'ride_core', services: ['core-primary', 'core-standby'], ids: [101, 102],
    port: Number(process.env.MYSQL_HA_CORE_WRITE_PORT ?? 13310) },
  { schema: 'ride_operations', services: ['operations-primary', 'operations-standby'], ids: [201, 202],
    port: Number(process.env.MYSQL_HA_OPERATIONS_WRITE_PORT ?? 13410) },
];
const mysqlCommand = 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql --protocol=TCP -h127.0.0.1 --user=root --connect-timeout=3 --batch --raw --skip-column-names';

function docker(args, input, timeout = 8000) {
  return new Promise((resolve, reject) => {
    const child = execFile('docker', args, { timeout, windowsHide: true }, (error, stdout, stderr) => {
      if (!error) return resolve(stdout.trim());
      const code = stderr.match(/ERROR \d+/)?.[0] ?? error.code ?? 'unknown';
      // MySQL and Compose diagnostics can include submitted SQL or credentials.
      const action = args[0] === 'compose' ? 'compose ' + args[5] : args[0];
      const statement = input ? ' ' + input.split(/[\s;]+/)[0] : '';
      reject(new Error('Docker ' + action + statement + ' failed (' + code + ').'));
    });
    child.stdin.on('error', () => {});
    child.stdin.end(input);
  });
}

function query(node, sql) {
  return docker(['exec', '-i', node.container, 'sh', '-c', mysqlCommand], sql + '\n');
}

function inspect(node) {
  return docker(['inspect', '--format', '{{json .State}}', node.container]).then(JSON.parse);
}

async function instance(node) {
  const [id, uuid, readOnly, superReadOnly, gtid] = (await query(node,
    'SELECT @@server_id, @@server_uuid, @@GLOBAL.read_only, @@GLOBAL.super_read_only, @@GLOBAL.gtid_executed;')).split('\t');
  if (Number(id) !== node.id || !/^[0-9a-f-]{36}$/i.test(uuid) || !/^[0-9a-f:,\s-]*$/i.test(gtid ?? '')) {
    throw new Error('Unexpected identity or GTID set on ' + node.service + '.');
  }
  if (node.uuid && uuid !== node.uuid) throw new Error('MySQL data directory changed for ' + node.service + '.');
  return { uuid, readOnly: readOnly === '1', superReadOnly: superReadOnly === '1', gtid: (gtid ?? '').replace(/\s/g, '') };
}

async function channel(node) {
  const rows = await query(node, [
    'SELECT c.HOST,c.AUTO_POSITION,s.SERVICE_STATE,a.SERVICE_STATE,s.RECEIVED_TRANSACTION_SET',
    'FROM performance_schema.replication_connection_configuration c',
    'JOIN performance_schema.replication_connection_status s USING (CHANNEL_NAME)',
    'JOIN performance_schema.replication_applier_status a USING (CHANNEL_NAME);',
  ].join(' '));
  if (!rows) return null;
  const [source, autoPosition, receiver, applier, received, ...extra] = rows.split('\t');
  if (extra.length || !/^[0-9a-f:,\s-]*$/i.test(received ?? '')) throw new Error('Unexpected replication channel.');
  return { source, autoPosition, receiver, applier, received: (received ?? '').replace(/\s/g, '') };
}

async function includesGtid(node, gtid) {
  if (!/^[0-9a-f:,-]*$/i.test(gtid)) throw new Error('Invalid stored GTID set.');
  return (await query(node, "SELECT GTID_SUBSET('" + gtid + "', @@GLOBAL.gtid_executed);")) === '1';
}

function proxy(port) {
  let target;
  const connections = new Set();
  const server = net.createServer(client => {
    if (!target) return client.destroy();
    const peer = net.connect(target, '127.0.0.1');
    const pair = [client, peer];
    connections.add(pair);
    function close() {
      client.destroy();
      peer.destroy();
      connections.delete(pair);
    }
    for (const socket of pair) {
      socket.on('error', close);
      socket.on('close', close);
    }
    client.pipe(peer).pipe(client);
  });

  return {
    listen: () => new Promise((accept, reject) => {
      server.once('error', reject);
      server.listen(port, '127.0.0.1', accept);
    }),
    route(nextPort) {
      if (target === nextPort) return;
      for (const pair of connections) for (const socket of pair) socket.destroy();
      target = nextPort;
    },
    close() {
      this.route();
      server.close();
    },
  };
}

async function save(group, next) {
  const temporary = group.file + '.tmp';
  await writeFile(temporary, JSON.stringify(next, null, 2) + '\n', { flush: true });
  await rename(temporary, group.file);
  group.state = next;
}

async function discover(group) {
  group.file = join(stateDirectory, group.schema + '.json');
  group.proxy = proxy(group.port);
  await group.proxy.listen();
  group.nodes = await Promise.all(group.services.map(async (service, index) => {
    const container = await docker([...compose, 'ps', '--all', '-q', service]);
    return { service, id: group.ids[index], container };
  }));
  if (group.nodes.some(node => !/^[a-f0-9]{12,64}$/i.test(node.container))) {
    throw new Error('Start the two MySQL containers for ' + group.schema + ' first.');
  }
  try {
    group.state = JSON.parse(await readFile(group.file, 'utf8'));
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
  }
  if (group.state) {
    if (!group.services.includes(group.state.writer) || !/^[0-9a-f:,-]*$/i.test(group.state.gtid ?? '')) {
      throw new Error('Invalid persisted role for ' + group.schema + '.');
    }
    for (const node of group.nodes) {
      node.uuid = group.state.uuids?.[node.service];
      if (!node.uuid) throw new Error('Missing persisted identity for ' + node.service + '.');
    }
    return;
  }

  const [primary, standby] = group.nodes;
  const [origin, replica, upstream, downstream] = await Promise.all([
    instance(primary), instance(standby), channel(primary), channel(standby),
  ]);
  if (upstream || downstream?.source !== primary.service ||
      downstream.receiver !== 'ON' || downstream.applier !== 'ON' || !replica.superReadOnly) {
    throw new Error('Complete the existing MySQL and Flyway bootstrap for ' + group.schema + ' first.');
  }
  // Every subsequent mysqld start is read-only, including a manual restart of the former writer.
  for (const node of group.nodes) await query(node, 'SET PERSIST_ONLY super_read_only = ON;');
  for (const [index, node] of group.nodes.entries()) node.uuid = [origin, replica][index].uuid;
  await save(group, { writer: primary.service, promoted: false, gtid: origin.gtid,
    uuids: Object.fromEntries(group.nodes.map(node => [node.service, node.uuid])) });
}

function bindAddress(port) {
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('Invalid MySQL write port.');
  return port;
}

async function openWriter(group, writer, peer) {
  const peerState = await inspect(peer);
  if (peerState.Running && !(await instance(peer)).superReadOnly) {
    throw new Error(peer.service + ' is writable. Refusing to publish two writers.');
  }
  const current = await instance(writer);
  const upstream = await channel(writer);
  if (current.gtid !== group.state.gtid && !(await includesGtid(writer, group.state.gtid))) {
    throw new Error(writer.service + ' is missing transactions from its last recorded state.');
  }
  if (upstream) {
    if (!group.state.promoted || upstream.source !== peer.service || upstream.autoPosition !== '1') {
      throw new Error(writer.service + ' has an unexpected upstream server.');
    }
    // The durable promotion decision follows relay drain. Remove the obsolete channel so it cannot restart.
    await query(writer, 'STOP REPLICA;');
    await query(writer, 'RESET REPLICA ALL;');
  }
  if (current.readOnly) await query(writer, 'SET GLOBAL read_only = OFF;');
  // Refresh the published port after a Docker-managed container start.
  const mapping = await docker([...compose, 'port', writer.service, '3306']);
  const match = /^127\.0\.0\.1:(\d+)$/.exec(mapping);
  if (!match) throw new Error('Writer must publish MySQL on loopback.');
  if (current.gtid !== group.state.gtid) await save(group, { ...group.state, gtid: current.gtid });
  group.proxy.route(bindAddress(Number(match[1])));
}

async function promote(group, writer, candidate) {
  const expected = await channel(candidate);
  if (!expected || expected.source !== writer.service || expected.autoPosition !== '1' ||
      !(await instance(candidate)).superReadOnly) {
    throw new Error(candidate.service + ' needs to be provisioned from the current writer.');
  }
  await query(candidate, 'STOP REPLICA IO_THREAD;');
  const stopped = await channel(candidate);
  const deadline = Date.now() + 15000;
  while (!(await includesGtid(candidate, stopped.received))) {
    if (Date.now() >= deadline) throw new Error('Standby has pending relay transactions.');
    await delay(500);
  }
  if (!(await includesGtid(candidate, group.state.gtid))) {
    throw new Error('Standby is missing transactions observed on the former writer.');
  }
  const errors = await query(candidate, [
    'SELECT COUNT(*) FROM (',
    'SELECT LAST_ERROR_NUMBER FROM performance_schema.replication_applier_status_by_worker',
    'UNION ALL SELECT LAST_ERROR_NUMBER FROM performance_schema.replication_applier_status_by_coordinator',
    ') AS applier WHERE LAST_ERROR_NUMBER <> 0;',
  ].join(' '));
  if (errors !== '0') throw new Error('Standby replication has SQL errors.');
  if ((await inspect(writer)).Running) throw new Error('Former writer restarted before promotion.');
  await query(candidate, 'STOP REPLICA;');
  const { gtid } = await instance(candidate);
  await save(group, { ...group.state, writer: candidate.service, promoted: true, gtid });
  console.log(group.schema + ': promoted ' + candidate.service + ' after Docker fenced ' + writer.service + '.');
}

async function tick(group) {
  const writer = group.nodes.find(node => node.service === group.state.writer);
  const peer = group.nodes.find(node => node !== writer);
  const status = await inspect(writer);
  if (status.Running && !status.Paused && !status.Restarting) {
    group.stoppedChecks = 0;
    await openWriter(group, writer, peer);
    return;
  }
  group.proxy.route();
  if (status.Running || !['exited', 'dead'].includes(status.Status)) return;
  group.stoppedChecks++;
  if (group.stoppedChecks >= 2) await promote(group, writer, peer);
}

async function main() {
  if (groups.some(group => !Number.isInteger(group.port) || group.port < 1 || group.port > 65535) ||
      groups[0].port === groups[1].port) throw new Error('Choose two distinct MySQL write ports.');
  await mkdir(stateDirectory, { recursive: true });
  const { name } = JSON.parse(await docker([...compose, 'config', '--format', 'json']));
  if (!/^[a-z0-9][a-z0-9_-]*$/.test(name)) throw new Error('Invalid Docker Compose project name.');
  const lockPath = join(tmpdir(), name + '.mysql-ha.lock');
  const lock = await open(lockPath, 'wx').catch(error => {
    if (error.code === 'EEXIST') throw new Error('A controller lock exists at ' + lockPath + '. Check the process before removing it.');
    throw error;
  });
  let stopping = false;
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => { stopping = true; });
  try {
    await lock.writeFile(String(process.pid) + '\n');
    for (const group of groups) {
      await discover(group);
      group.stoppedChecks = 0;
      console.log(group.schema + ': write endpoint 127.0.0.1:' + group.port + '.');
    }
    while (!stopping) {
      await Promise.all(groups.map(async group => {
        try {
          await tick(group);
          group.lastError = undefined;
        } catch (error) {
          group.proxy.route();
          if (group.lastError !== error.message) console.error(group.schema + ': ' + error.message);
          group.lastError = error.message;
        }
      }));
      if (!stopping) await delay(2000);
    }
  } finally {
    for (const group of groups) group.proxy?.close();
    await lock.close();
    await rm(lockPath, { force: true });
  }
}

main().catch(error => { console.error(error.message); process.exitCode = 1; });
