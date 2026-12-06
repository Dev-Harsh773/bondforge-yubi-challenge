IMAGE_NAME := bondforge:1.0.0
TEST_IMAGE_NAME := bondforge-test:1.0.0

.PHONY: build test run clean

build:
	docker build -t $(IMAGE_NAME) .

test:
	docker build --target builder -t $(TEST_IMAGE_NAME) .
	docker run --rm $(TEST_IMAGE_NAME) mvn -q test

run: build
	docker run --rm -v "$(CURDIR)/data:/app/data:ro" -v "$(CURDIR)/config:/app/config:ro" -v "$(CURDIR)/out:/app/out" $(IMAGE_NAME) selfcheck

clean:
	rm -rf target out
	-docker rmi -f $(IMAGE_NAME) $(TEST_IMAGE_NAME) 2>/dev/null || true
