IMAGE_NAME := bondforge:1.0.0
TEST_IMAGE_NAME := bondforge-test:1.0.0

.PHONY: build test run bench golden clean

build:
	docker build -t $(IMAGE_NAME) .

test:
	docker build --target test-builder -t $(TEST_IMAGE_NAME) .
	docker run --rm $(TEST_IMAGE_NAME) mvn -q test

run: build
	docker run --rm -v "$(CURDIR)/data:/app/data:ro" -v "$(CURDIR)/config:/app/config:ro" -v "$(CURDIR)/out:/app/out" $(IMAGE_NAME) selfcheck

bench: build
	docker run --rm $(IMAGE_NAME) bench all

golden:
	docker build -f scripts/Dockerfile.golden -t bondforge-golden:1.0.0 .
	docker run --rm -v "$(CURDIR)/data:/app/data" bondforge-golden:1.0.0

clean:
	rm -rf target out
	-docker rmi -f $(IMAGE_NAME) $(TEST_IMAGE_NAME) 2>/dev/null || true
