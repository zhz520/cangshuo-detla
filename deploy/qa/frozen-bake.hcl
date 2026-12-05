# Actions supplies the checked-out SHA and validated version. No push, no registry.
variable "GITHUB_SHA" { default = "" }
variable "SUFFIX" { default = "" }

group "default" { targets = ["backend", "admin", "h5"] }

target "base" {
  platforms = ["linux/amd64"]
  labels = { "org.opencontainers.image.revision" = GITHUB_SHA }
}

target "backend" {
  inherits = ["base"]
  context = "./delta-game"
  dockerfile = "Dockerfile"
  tags = ["kk-520-backend:${SUFFIX}"]
  cache-from = ["type=gha,version=2,scope=delta-frozen-backend"]
  cache-to = ["type=gha,version=2,scope=delta-frozen-backend,mode=max,timeout=120s,ignore-error=true"]
}

target "admin" {
  inherits = ["base"]
  context = "."
  dockerfile = "delta-admin-ui/Dockerfile"
  args = { SERVER_STAGE = "server520" }
  tags = ["kk-520-admin:${SUFFIX}"]
  cache-from = ["type=gha,version=2,scope=delta-frozen-admin"]
  cache-to = ["type=gha,version=2,scope=delta-frozen-admin,mode=max,timeout=120s,ignore-error=true"]
}

target "h5" {
  inherits = ["base"]
  context = "."
  dockerfile = "delta-h5/Dockerfile"
  target = "home-ssr"
  args = {
    SERVER_STAGE = "server520"
    SSR_PUBLIC_ORIGIN = "https://kk.idcgov.cn"
    RENDERER_NODE_IMAGE = "node:22.23.3-alpine3.24@sha256:0a7108bf6c7bf5de370ffb1a3ed6be93d405b43ff159f681a8d18c0e2bc2e402"
  }
  tags = ["kk-520-h5:${SUFFIX}"]
  cache-from = ["type=gha,version=2,scope=delta-frozen-h5"]
  cache-to = ["type=gha,version=2,scope=delta-frozen-h5,mode=max,timeout=120s,ignore-error=true"]
}
