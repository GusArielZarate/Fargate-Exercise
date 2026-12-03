FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY *.go ./
RUN CGO_ENABLED=0 go build -ldflags="-s -w" -o /orders-api .

FROM alpine:3.20
RUN apk add --no-cache ca-certificates && mkdir -p /data
ENV PORT=8002 \
    DB_ENGINE=sqlite \
    SQLITE_PATH=/data/orders.db
COPY --from=build /orders-api /usr/local/bin/orders-api
EXPOSE 8002
CMD ["orders-api"]
