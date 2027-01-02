FROM golang:1.27-alpine AS build
ARG TARGETARCH
WORKDIR /app
RUN apk add --no-cache ca-certificates
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 GOOS=linux GOARCH=${TARGETARCH:-amd64} go build -o /out/ysocial ./cmd/api

FROM alpine:3.20
RUN apk add --no-cache ca-certificates
WORKDIR /app 

COPY --from=build /out/ysocial /app/ysocial

EXPOSE ${PORT:-3100}
ENV PORT=${PORT:-3100}
CMD ["/app/ysocial"]