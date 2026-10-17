.PHONY: help build dev dev-down dev-logs clean

SPRING_PROFILE ?= prod

help: ## Show this help message
	@echo 'Usage: make [target]'
	@echo ''
	@echo 'Available targets:'
	@awk 'BEGIN {FS = ":.*?## "} /^[a-zA-Z_-]+:.*?## / {printf "  %-15s %s\n", $$1, $$2}' $(MAKEFILE_LIST)

build: ## Build production Docker image
	docker build --platform linux/amd64 \
		--build-arg SPRING_PROFILES_ACTIVE=$(SPRING_PROFILE) \
		-t salty-vote:latest .

dev: ## Start local dev (postgres only)
	docker compose -f config/local-dev/docker-compose.yml up -d

dev-down: ## Stop local dev
	docker compose -f config/local-dev/docker-compose.yml down

dev-logs: ## Tail local dev logs
	docker compose -f config/local-dev/docker-compose.yml logs -f

clean: ## Remove everything
	docker compose -f config/local-dev/docker-compose.yml down -v
	docker rmi salty-vote:latest 2>/dev/null || true
