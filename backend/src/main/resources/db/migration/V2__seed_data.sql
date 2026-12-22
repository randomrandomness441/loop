INSERT INTO users (name) VALUES ('Asha'), ('Bikash'), ('Charlotte');

INSERT INTO clinics (name, address, country, time_zone) VALUES
    ('Lakeside Clinic', '12 MG Road, Bengaluru', 'India', 'Asia/Kolkata'),
    ('Himal Clinic', '45 Durbar Marg, Kathmandu', 'Nepal', 'Asia/Kathmandu'),
    ('Riverside Clinic', '8 Borough High Street, London', 'United Kingdom', 'Europe/London');

INSERT INTO doctors (name, specialty) VALUES
    ('Dr. Meera Rao', 'Cardiology'),
    ('Dr. Suman Shrestha', 'Dermatology'),
    ('Dr. Emily Clarke', 'General practice');

-- 16 slots a day (09:00 to 17:00 in the clinic's own time zone), for 30 days starting tomorrow.
-- "AT TIME ZONE" turns the clinic's local time into an exact moment.
INSERT INTO slots (clinic_id, doctor_id, starts_at, ends_at, status)
SELECT clinic_id, doctor_id, starts_at, starts_at + interval '30 minutes', 'AVAILABLE'
FROM (
    SELECT clinics.id AS clinic_id,
           doctors.id AS doctor_id,
           ((now() AT TIME ZONE clinics.time_zone)::date + day_number
               + time '09:00' + slot_number * interval '30 minutes') AT TIME ZONE clinics.time_zone AS starts_at
    FROM (VALUES ('Lakeside Clinic', 'Dr. Meera Rao'),
                 ('Himal Clinic', 'Dr. Suman Shrestha'),
                 ('Riverside Clinic', 'Dr. Emily Clarke')) AS works_at (clinic_name, doctor_name)
    JOIN clinics ON clinics.name = works_at.clinic_name
    JOIN doctors ON doctors.name = works_at.doctor_name
    CROSS JOIN generate_series(1, 30) AS day_number
    CROSS JOIN generate_series(0, 15) AS slot_number
) AS new_slots;
