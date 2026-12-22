#!/bin/bash
# Usage: run.sh on|off    (whether the cleanup job runs)
# Creates the database app_load from scratch, runs the app on port 8081, sends the load, then checks the database.
set -euo pipefail
cd "$(dirname "$0")/.."

JOB=$1
HOLD_SECONDS=3
PAYMENT_SECONDS=2
CHECKER_ID=1001 # a user that the simulation does not use
OUT=load-test/target/job-$JOB
# Every 5 seconds instead of every minute, so that the job runs many times during the load
[ "$JOB" = on ] && SCHEDULE='*/5 * * * * *' || SCHEDULE='-'
FAILED=0

# The database name is fixed here, so this can never touch app or app_test
psql_load() { docker compose -f ../docker-compose.yml exec -T db psql -U app -d app_load -v ON_ERROR_STOP=1 "$@"; }

if lsof -nP -iTCP:8081 -sTCP:LISTEN >/dev/null; then echo "Port 8081 is in use"; exit 1; fi
mkdir -p "$OUT"
docker compose -f ../docker-compose.yml exec -T db psql -U app -d postgres -q \
    -c 'DROP DATABASE IF EXISTS app_load WITH (FORCE)' -c 'CREATE DATABASE app_load'

"${JAVA_HOME:+$JAVA_HOME/bin/}java" -jar target/app-0.0.1-SNAPSHOT.jar --server.port=8081 \
    --spring.datasource.url=jdbc:postgresql://localhost:5432/app_load \
    --booking.hold-duration=${HOLD_SECONDS}s --booking.payment-duration=${PAYMENT_SECONDS}s \
    "--booking.cleanup-schedule=$SCHEDULE" > "$OUT/app.log" 2>&1 &
APP=$!
trap 'kill $APP 2>/dev/null || true' EXIT
for _ in $(seq 60); do curl -sf localhost:8081/api/health >/dev/null && break; sleep 0.5; done
curl -sf localhost:8081/api/health >/dev/null || { echo "The app did not start, see $OUT/app.log"; exit 1; }
psql_load -q < load-test/seed.sql

echo "=== Load, cleanup job $JOB ==="
# The plugin wants commas between the jvmArgs
./mvnw -B -q -f load-test/pom.xml gatling:test -Dgatling.simulationClass=BookingSimulation \
    -Dgatling.jvmArgs="-DholdSeconds=$HOLD_SECONDS,-DpaymentSeconds=$PAYMENT_SECONDS,-DconfirmedFile=$PWD/$OUT/confirmed.csv" \
    | tee "$OUT/gatling.log" | sed -n '/^200 responses/,$p' || FAILED=1

echo "=== After the last deadline, cleanup job $JOB ==="
sleep $((HOLD_SECONDS + PAYMENT_SECONDS + 7)) # the last deadline, then one run of the job
psql_load -q -c '\copy confirmed FROM STDIN WITH (FORMAT csv)' < "$OUT/confirmed.csv"
psql_load -f - < load-test/check.sql
VIOLATIONS=$(psql_load -qAt < load-test/check.sql | awk -F'|' '{ sum += $2 } END { print sum }')
[ "$VIOLATIONS" = 0 ] || FAILED=1
psql_load -c 'SELECT status, count(*) FROM slots GROUP BY status' \
    -c 'SELECT count(*) AS confirmed_answers, count(DISTINCT slot_id) AS confirmed_slots FROM confirmed'

EXPIRED=$(psql_load -qAt -c "SELECT count(*) FROM slots WHERE status IN ('HELD', 'PAYING') AND hold_expires_at <= now()")
echo "Expired rows still in the table: $EXPIRED"
if [ "$JOB" = on ] && [ "$EXPIRED" != 0 ]; then echo "The cleanup job should have freed them"; FAILED=1; fi

# One user holds every unbooked slot, one after the other. Each must answer 200.
psql_load -qAt -c "SELECT id FROM slots WHERE status <> 'BOOKED' AND starts_at > now() ORDER BY id" > "$OUT/unbooked.txt"
while read -r SLOT; do
    curl -s -o /dev/null -w '%{http_code}\n' -X POST -H "X-User-Id: $CHECKER_ID" "localhost:8081/api/slots/$SLOT/hold" </dev/null
done < "$OUT/unbooked.txt" > "$OUT/rehold.txt"
echo "Holding every unbooked slot again, answers by status code:"; sort "$OUT/rehold.txt" | uniq -c
if [ "$(grep -c '^200$' "$OUT/rehold.txt")" != "$(wc -l < "$OUT/unbooked.txt" | tr -d ' ')" ]; then FAILED=1; fi

LOGGED=$(grep -cE ' (WARN|ERROR) .*(Unhandled error|Database constraint)|deadlock' "$OUT/app.log" || true)
echo "Errors in the app's log: $LOGGED"
[ "$LOGGED" = 0 ] || FAILED=1

if [ $FAILED = 0 ]; then echo "PASSED, cleanup job $JOB"; else echo "FAILED, cleanup job $JOB. See $OUT"; fi
exit $FAILED
