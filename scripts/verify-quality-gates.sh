#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${ROOT_DIR}"

RUN_MUTATION=false
RUN_SECURITY=false

while [[ $# -gt 0 ]]; do
  case "$1" in
    --mutation)
      RUN_MUTATION=true
      shift
      ;;
    --security)
      RUN_SECURITY=true
      shift
      ;;
    --all)
      RUN_MUTATION=true
      RUN_SECURITY=true
      shift
      ;;
    -h|--help)
      cat <<'EOF'
Usage: ./scripts/verify-quality-gates.sh [--mutation] [--security] [--all]

Runs Kestrel's quality guardrails:
  Default (no flags): Spotless, Checkstyle, Enforcer, Error Prone + NullAway + Concurrency,
                      Surefire, JaCoCo (>= 90% line / >= 80% complexity), and ArchUnit.
  --mutation:         Also runs Pitest mutation testing (>= 85% threshold) on core modules.
  --security:         Also runs OWASP Dependency-Check (fails on CVSS >= 7).
  --all:              Runs all checks above.
EOF
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

echo "==> Running full 50-module verify (Spotless, Checkstyle, Enforcer, Error Prone, NullAway, JaCoCo, ArchUnit)..."
./mvnw spotless:check clean verify

if [[ "${RUN_MUTATION}" == "true" ]]; then
  echo "==> Running Pitest mutation testing on core and runtime feature modules (>= 85% threshold)..."
  ./mvnw test-compile org.pitest:pitest-maven:mutationCoverage \
    -Pmutation-testing \
    -pl kestrel-core,kestrel-aot-core,kestrel-media-json,kestrel-aot-media-json,kestrel-features-config,kestrel-features-cors,kestrel-features-http-client,kestrel-features-jdbc,kestrel-features-mapping,kestrel-features-observability,kestrel-features-openapi,kestrel-features-scheduling,kestrel-features-security,kestrel-features-static-files,kestrel-features-validation -am
fi

if [[ "${RUN_SECURITY}" == "true" ]]; then
  echo "==> Running OWASP Dependency-Check aggregate scan (CVSS >= 7 fail threshold)..."
  ARGS=(-DskipTests -Djacoco.skip=true -Dspotless.check.skip=true -Dcheckstyle.skip=true -Psecurity-audit)
  if [[ -n "${NVD_API_KEY:-}" ]]; then
    ARGS+=("-DnvdApiKey=${NVD_API_KEY}")
  fi
  ./mvnw verify "${ARGS[@]}"
fi

echo "==> All requested quality gates passed."
