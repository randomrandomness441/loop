# Uses your own JAVA_HOME if it is set. If not, uses Homebrew's Java 21 when it is installed.
HOMEBREW_JAVA := /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
ifneq ($(wildcard $(HOMEBREW_JAVA)),)
export JAVA_HOME ?= $(HOMEBREW_JAVA)
endif

# First time only: local settings and frontend packages
setup:
	[ -f .env ] || cp .env.example .env
	cd frontend && npm ci

db:
	docker info >/dev/null 2>&1 || colima start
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

.PHONY: setup db backend frontend test load-test reset-db
