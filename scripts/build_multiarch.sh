#!/usr/bin/env bash
# ==============================================================================
# SproutMemo 多架构镜像构建与发布脚本 (Buildx Multi-Arch)
# 支持平台: linux/amd64 (x86_64), linux/arm64 (aarch64), linux/arm/v7 (arm32)
# ==============================================================================
set -euo pipefail

# 默认发布标签为 0.12-multiarch，同时同步推送到 latest
VERSION="${1:-0.12-multiarch}"
REGISTRY="${DOCKER_REGISTRY:-crpi-tyyqcg8a2rpatesk.cn-shanghai.personal.cr.aliyuncs.com/zixidaxian}"
PLATFORMS="linux/amd64,linux/arm64,linux/arm/v7"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "${SCRIPT_DIR}")"

cd "${PROJECT_ROOT}"

echo "=================================================================="
echo "🚀 开始构建 SproutMemo 多架构镜像"
echo "📦 发布版本: ${VERSION} & latest"
echo "🌐 目标架构: ${PLATFORMS}"
echo "🏢 目标仓库: ${REGISTRY}"
echo "=================================================================="

# 1. 登录容器镜像服务 (若提供了 DOCKER_USERNAME 与 DOCKER_PASSWORD)
if [[ -n "${DOCKER_USERNAME:-}" && -n "${DOCKER_PASSWORD:-}" ]]; then
  echo "🔑 正在登录容器镜像服务..."
  echo "${DOCKER_PASSWORD}" | docker login -u "${DOCKER_USERNAME}" --password-stdin "${REGISTRY%%/*}"
else
  echo "ℹ️ 未提供 DOCKER_USERNAME/DOCKER_PASSWORD 环境变量，将使用当前 Docker 客户端已保存的登录凭证。"
fi

# 2. 检查并初始化 QEMU 多架构模拟器 (使用国内华为云 SWR 镜像加速)
echo "⚙️ 正在检查/注册 QEMU 模拟器..."
docker run --privileged --rm swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/tonistiigi/binfmt --install all || true

# 3. 检查并配置 Docker Buildx 构建器
BUILDER_NAME="sproutmemo-builder"
if ! docker image inspect "moby/buildkit:buildx-stable-1" >/dev/null 2>&1; then
  echo "📥 正在加速拉取 Buildx 编译引擎..."
  docker pull swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/moby/buildkit:buildx-stable-1
  docker tag swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/moby/buildkit:buildx-stable-1 moby/buildkit:buildx-stable-1
  docker rmi swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/moby/buildkit:buildx-stable-1 2>/dev/null || true
fi

if ! docker buildx inspect "${BUILDER_NAME}" >/dev/null 2>&1; then
  echo "🔧 创建新的 Buildx 容器构建器: ${BUILDER_NAME}..."
  docker buildx create --name "${BUILDER_NAME}" \
    --driver docker-container \
    --driver-opt network=host \
    --bootstrap --use
else
  echo "🔧 切换到现有的 Buildx 容器构建器: ${BUILDER_NAME}..."
  docker buildx use "${BUILDER_NAME}"
fi

# 4. 确保阿里云 ACR 中永久托管多架构基础镜像与按 requirements.txt 哈希命名的后端依赖基础镜像
ensure_mirrored_base() {
  local target_ref="$1"
  local source_ref="$2"
  local target_platforms="$3"
  if docker buildx imagetools inspect "${target_ref}" >/dev/null 2>&1; then
    echo "✅ 复用阿里云 ACR 已固化的基础镜像: ${target_ref}"
    return 0
  fi
  echo "📦 首次镜像固化并推送到阿里云 ACR: ${target_ref} (${target_platforms})..."
  printf 'FROM %s\n' "${source_ref}" | docker buildx build \
    --platform "${target_platforms}" \
    --provenance=false \
    -t "${target_ref}" \
    --push \
    -
}

SRC_PYTHON_BASE="docker.m.daocloud.io/library/python:3.11-slim@sha256:07d4824036af339fa1b6ef769cc99d9c10a141769538b52b3b597c84f7a7b535"
SRC_NGINX_BASE="docker.m.daocloud.io/library/nginx:alpine@sha256:db35bfc6b2951e7f8a72db5db120288c127ffaeeb4a6d4b95a26fead017d5913"
SRC_NODE_BASE="swr.cn-north-4.myhuaweicloud.com/ddn-k8s/docker.io/library/node:20-slim@sha256:2bcc8259257cdd4e0ceff9fd881ccdae02ccdfc0b4447c27819a4069d35e2246"

ACR_PYTHON_BASE="${REGISTRY}/sproutmemo-backend:python311-base"
ACR_NGINX_BASE="${REGISTRY}/sproutmemo-web:nginx-base"
ACR_NODE_BASE="${REGISTRY}/sproutmemo-web:node20-base"

REQ_HASH="$(sha256sum ./sproutmemo-api/requirements.txt | awk '{print substr($1,1,12)}')"
ACR_BACKEND_DEPS="${REGISTRY}/sproutmemo-backend:base-${REQ_HASH}"
ACR_BACKEND_DEPS_LATEST="${REGISTRY}/sproutmemo-backend:base-latest"

ensure_mirrored_base "${ACR_PYTHON_BASE}" "${SRC_PYTHON_BASE}" "${PLATFORMS}"
ensure_mirrored_base "${ACR_NGINX_BASE}" "${SRC_NGINX_BASE}" "${PLATFORMS}"
ensure_mirrored_base "${ACR_NODE_BASE}" "${SRC_NODE_BASE}" "linux/amd64"

echo ""
echo "------------------------------------------------------------------"
echo "🔍 检查后端依赖基础镜像: ${ACR_BACKEND_DEPS}"
echo "------------------------------------------------------------------"
if docker buildx imagetools inspect "${ACR_BACKEND_DEPS}" >/dev/null 2>&1; then
  echo "✅ 命中阿里云 ACR 已固化的后端依赖镜像 (跳过 GCC/Rust 与 ARMv7 QEMU 编译)"
else
  echo "🛠️ requirements.txt 变更 (hash=${REQ_HASH})，基于 ACR python311-base 编译并固化全平台依赖镜像..."
  docker buildx build \
    --platform "${PLATFORMS}" \
    --target deps-base \
    --build-arg PYTHON_BASE="${ACR_PYTHON_BASE}" \
    -t "${ACR_BACKEND_DEPS}" \
    -t "${ACR_BACKEND_DEPS_LATEST}" \
    --push \
    ./sproutmemo-api
fi

# 5. 构建并推送后端应用镜像 (sproutmemo-backend) — 仅叠加业务源码
echo ""
echo "------------------------------------------------------------------"
echo "🔨 开始构建并推送多架构后端镜像: sproutmemo-backend"
echo "------------------------------------------------------------------"
docker buildx build \
  --platform "${PLATFORMS}" \
  --build-arg RUNTIME_BASE="${ACR_BACKEND_DEPS}" \
  -t "${REGISTRY}/sproutmemo-backend:${VERSION}" \
  -t "${REGISTRY}/sproutmemo-backend:latest" \
  --push \
  ./sproutmemo-api

# 6. 构建并推送前端 Web 镜像 (sproutmemo-web) — 直接从 ACR 拉取基础镜像
echo ""
echo "------------------------------------------------------------------"
echo "🔨 开始构建并推送多架构前端镜像: sproutmemo-web"
echo "------------------------------------------------------------------"
docker buildx build \
  --platform "${PLATFORMS}" \
  --build-arg NODE_BASE="${ACR_NODE_BASE}" \
  --build-arg NGINX_BASE="${ACR_NGINX_BASE}" \
  -t "${REGISTRY}/sproutmemo-web:${VERSION}" \
  -t "${REGISTRY}/sproutmemo-web:latest" \
  --push \
  ./sproutmemo-web

echo ""
echo "=================================================================="
echo "✅ 所有多架构镜像已成功构建并推送到阿里云容器镜像仓库！"
echo "📋 镜像清单核验 (Manifest Inspection):"
echo "=================================================================="
docker buildx imagetools inspect "${REGISTRY}/sproutmemo-backend:${VERSION}"
echo "------------------------------------------------------------------"
docker buildx imagetools inspect "${REGISTRY}/sproutmemo-web:${VERSION}"
echo "=================================================================="
