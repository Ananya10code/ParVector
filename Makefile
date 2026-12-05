.PHONY: run test server build clean docker

build:
	mvn -B clean package

test:
	mvn -B test

run: build
	java -jar target/parvector-bond-engine.jar --batch

server: build
	java -jar target/parvector-bond-engine.jar --server

docker:
	docker build -t parvector-bond-engine . && docker run --rm parvector-bond-engine

clean:
	mvn -B clean
