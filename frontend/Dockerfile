FROM node:22-alpine AS build
WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.29-alpine
# Connects the published package to this repository, which lets CI push it.
LABEL org.opencontainers.image.source="https://github.com/sania089/llm-gateway-observability-layer-"
# The base image lags behind Alpine's security fixes.
USER root
RUN apk upgrade --no-cache
USER 101
# The image renders this template at start; only GATEWAY_* variables are substituted.
ENV GATEWAY_URL=http://gateway:8080 NGINX_ENVSUBST_FILTER=GATEWAY_
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /build/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --retries=3 CMD wget -q -O /dev/null http://127.0.0.1:8080/ || exit 1
