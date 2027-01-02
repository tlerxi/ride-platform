<script>
export default {}
</script>

<style>
page {
  --ride-primary: #f75b0b;
  --ride-primary-strong: #be4300;
  --ride-on-primary: #ffffff;
  --ride-ink: #1d1d1f;
  --ride-muted: #69696f;
  --ride-background: #f5f5f7;
  --ride-surface: #ffffff;
  --ride-soft: #fff3e9;
  --ride-line: #e7e7eb;
  --ride-active-line: #ffb381;
  --ride-action: linear-gradient(105deg, #ff790d, #f95508);
  --ride-logo: linear-gradient(150deg, #ff9639, #ff5900 75%);
  --ride-dark: linear-gradient(125deg, #353537, #18181b);
  --ride-start: #168968;
  --ride-radius: 18px;
  font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif;
  --ride-tabbar-offset: env(safe-area-inset-bottom, 0px);
  --ride-tabbar-space: calc(72px + var(--ride-tabbar-offset));
  --ride-launch-background: #ffffff;
  background: var(--ride-background);
  color: var(--ride-ink);
}
.ride-tab-page { box-sizing: border-box; padding-bottom: var(--ride-tabbar-space); }
</style>
