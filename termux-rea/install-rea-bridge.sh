#!/usr/bin/env bash
# Jalankan di Debian (proot-distro) TANPA sudo di depan: bash install-rea-bridge.sh
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; APP="$HOME/rea-bridge"
if [ -n "${SUDO_USER:-}" ]; then echo "Jalankan tanpa sudo di depan."; exit 1; fi
SUDO=""; [ "$(id -u)" -eq 0 ] || SUDO="sudo"

$SUDO apt-get update
$SUDO apt-get install -y curl ca-certificates unzip procps python3 binutils default-jdk-headless
if ! node -e 'const [a,b]=process.versions.node.split(".").map(Number);process.exit(a===24&&b>=22?0:1)' 2>/dev/null; then
  curl -fsSL https://deb.nodesource.com/setup_24.x | $SUDO bash -
  $SUDO apt-get install -y nodejs
fi
if ! command -v jadx >/dev/null; then
  curl -fsSL -o /tmp/jadx.zip https://github.com/skylot/jadx/releases/download/v1.5.1/jadx-1.5.1.zip
  $SUDO unzip -qo /tmp/jadx.zip -d /opt/jadx; $SUDO ln -sf /opt/jadx/bin/jadx /usr/local/bin/jadx
fi
command -v rea >/dev/null || $SUDO npm i -g rea-agents

mkdir -p "$APP"; cp "$HERE/rea-bridge.mjs" "$APP/"
[ -f "$APP/.env" ] || (umask 077; echo "APP_TOKEN=$(head -c32 /dev/urandom | od -An -tx1 | tr -d ' \n')" > "$APP/.env")
printf '#!/usr/bin/env bash\ncd "%s" && set -a && . ./.env && set +a && exec node rea-bridge.mjs\n' "$APP" > "$HOME/start-rea.sh"
chmod +x "$HOME/start-rea.sh"
set -a; . "$APP/.env"; set +a
echo; echo "URL   : http://127.0.0.1:7860/mcp"; echo "TOKEN : $APP_TOKEN"; echo "Lain kali: ~/start-rea.sh"; echo
cd "$APP" && exec node rea-bridge.mjs
