export JAVA_HOME := /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home

db:
	colima status >/dev/null 2>&1 || colima start
	docker compose up -d --wait

backend:
	cd backend && ./mvnw -q spring-boot:run

frontend:
	cd frontend && npm run dev

test:
	cd backend && ./mvnw -B test
	cd frontend && npm run lint && npm test && npm run build

load-test:
	cd backend && ./mvnw -B -q package -DskipTests
	cd backend && load-test/run.sh on
	cd backend && load-test/run.sh off

reset-db:
	docker compose down -v
	$(MAKE) db

.PHONY: db backend frontend test load-test reset-db
