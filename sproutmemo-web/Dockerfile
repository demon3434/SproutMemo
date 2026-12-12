# Stage 1: Build Web application (Fast native build on builder platform)
ARG NODE_BASE=swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/library/node:20-slim@sha256:2bcc8259257cdd4e0ceff9fd881ccdae02ccdfc0b4447c27819a4069d35e2246
ARG NGINX_BASE=docker.m.daocloud.io/library/nginx:alpine@sha256:db35bfc6b2951e7f8a72db5db120288c127ffaeeb4a6d4b95a26fead017d5913
FROM --platform=$BUILDPLATFORM ${NODE_BASE} AS build-stage

WORKDIR /app
COPY package*.json ./
RUN npm install --registry=https://registry.npmmirror.com
COPY . .
RUN npm run build

# Stage 2: Target-platform Nginx server
FROM ${NGINX_BASE}

COPY --from=build-stage /app/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf

# OCI Image Metadata Labels
LABEL org.opencontainers.image.title="SproutMemo Web" \
      org.opencontainers.image.description="知拾 Web 前端 (多架构支持: linux/amd64, linux/arm64, linux/arm/v7)" \
      org.opencontainers.image.vendor="SproutMemo"

EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]

