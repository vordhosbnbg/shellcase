#!/bin/bash
# Invoked through ~/shellcase. Keep installations independent of account state.
set -eu
case "$1" in
  t3) exec "$2/t3" --version ;;
  node) exec "$2/bin/node" --version ;;
  claude) exec "$2/claude" --version ;;
  antigravity) exec "$2/agy" --version ;;
  provider-login|provider-check|provider-logout)
    if [[ "$1" == provider-login && -t 0 ]]; then stty -echo; fi
    exec "$SC_DIR/node/bin/node" "$SHELLCASE_HOME/provider.mjs" "$1" "$2" "$3"
    ;;
  codex)
    "$2/bin/codex" --version
    if ! (command -v python3 && command -v git && python3 -c 'import venv') >/dev/null; then
      sudo apt-get update
      sudo env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends python3 python3-venv git
    fi
    ;;
  serve)
    if [[ ! -x "$SC_DIR/codex/bin/codex" ]]; then
      exec t3 serve --host 127.0.0.1 --port "$2" --no-browser
    fi
    # Codex writes its catalog during the first authenticated provider refresh.
    opts=()
    if [[ -s "$CODEX_HOME/models_cache.json" ]]; then
      opts=(--direct-tools --hosted-search)
      # T3's probe environment is an implementation detail. Recheck it on upgrades.
      if [[ ${MISE_OFFLINE:-} != 1 ]] &&
         version=$(NO_COLOR=1 timeout 3 "$SC_DIR/t3/t3" --version 2>/dev/null) &&
         [[ $version == 't3 v0.1.16' ]]; then
        opts+=(--native-discovery)
      fi
    fi
    exec python3 "$HOME/cortex-runtime.py" --port "$2" "${opts[@]}"
    ;;
  pair) exec t3 auth pairing create --base-dir "$T3CODE_HOME" --ttl 5m --label Shellcase --base-url "$2" ;;
  link) exec t3 connect link --headless --base-dir "$T3CODE_HOME" ;;
  status) exec t3 connect status --base-dir "$T3CODE_HOME" --json ;;
  logout) exec t3 connect logout --base-dir "$T3CODE_HOME" ;;
  login) exec python3 "$HOME/cortex-login.py" ;;
  check) exec codex login status ;;
  codex-logout) exec "$SC_DIR/codex/bin/codex" logout ;;
  run) exec bash -c "$2" ;;
  *) exit 2 ;;
esac
