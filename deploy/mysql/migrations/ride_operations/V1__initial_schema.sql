CREATE TABLE ride_operations.user_account (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    email VARCHAR(254) NOT NULL,
    display_name VARCHAR(64) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uq_email (email)
);

CREATE TABLE ride_operations.service_city (
    city_code VARCHAR(12) PRIMARY KEY,
    city_name VARCHAR(64) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE ride_operations.vehicle (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    city_code VARCHAR(12) NOT NULL,
    plate_no VARCHAR(16) NOT NULL,
    passenger_seats SMALLINT NOT NULL CHECK (passenger_seats > 0),
    UNIQUE KEY uq_plate (plate_no),
    FOREIGN KEY (city_code) REFERENCES ride_operations.service_city (city_code)
);

CREATE TABLE ride_operations.driver_profile (
    account_id BIGINT PRIMARY KEY,
    city_code VARCHAR(12) NOT NULL,
    vehicle_id BIGINT NULL,
    review_status VARCHAR(16) NOT NULL,
    UNIQUE KEY uq_driver_vehicle (vehicle_id),
    FOREIGN KEY (account_id) REFERENCES ride_operations.user_account (id),
    FOREIGN KEY (city_code) REFERENCES ride_operations.service_city (city_code),
    FOREIGN KEY (vehicle_id) REFERENCES ride_operations.vehicle (id)
);