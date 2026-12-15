FROM golang:1.27-alpine AS build
WORKDIR /src
COPY go.mod ./
COPY *.go ./
RUN CGO_ENABLED=0 go build -ldflags="-s -w" -o /weather-worker .

FROM alpine:3.22
RUN adduser -D worker
COPY --from=build /weather-worker /usr/local/bin/
USER worker
ENTRYPOINT ["weather-worker"]