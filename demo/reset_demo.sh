#!/bin/bash
# Rebuilds the demo restaurant's database (swadmahal_demo) from scratch:
#   1. the real database's table layout, no data
#   2. the real restaurant's SETTINGS only (menu, offers setup, checklists, free
#      items…), then cleaned by sanitize.sql
#   3. ~90 days of made-up activity from generate.py
# and restarts the demo backend + rider backend so nothing stale is cached.
#
# Nothing here reads real orders, customers, staff, riders or payments.
# Runs nightly (swadmahal-demo-reset.timer) and on demand.
set -euo pipefail

SRC=swadmahal
DEMO=swadmahal_demo
DIR="$(cd "$(dirname "$0")" && pwd)"
SETTINGS_TABLES="menu_items menu_config outlets freebies closing_tasks prep_checklist_items prep_checklist_slots
  stock_items promobot_rules promobot_settings promo_engine_config promo_engine_arms profit_floor_config
  profit_floor_outlets meal_nudge_slots products_seq"

log() { echo "[demo-reset $(date -u +%FT%TZ)] $*"; }

systemctl stop swadmahal-demo swadmahal-rider-demo 2>/dev/null || true

log "fresh database"
mariadb -e "DROP DATABASE IF EXISTS $DEMO; CREATE DATABASE $DEMO CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci;"
mariadb-dump --no-data --skip-triggers --skip-add-locks "$SRC" | mariadb "$DEMO"

log "settings from the real restaurant"
# shellcheck disable=SC2086
mariadb-dump --no-create-info --skip-triggers --skip-add-locks "$SRC" $SETTINGS_TABLES | mariadb "$DEMO"
# Promo codes staff made (not personal ones, not auto-made shop/AI codes — those regenerate).
mariadb-dump --no-create-info --skip-triggers --skip-add-locks "$SRC" promo_codes \
  --where="phone IS NULL AND source IS NULL" | mariadb "$DEMO"
mariadb "$DEMO" < "$DIR/sanitize.sql"

log "made-up history"
python3 "$DIR/generate.py" --db "$DEMO" --days 90 | mariadb "$DEMO"

log "starting demo services"
systemctl start swadmahal-rider-demo
systemctl start swadmahal-demo
for i in $(seq 1 45); do
  if curl -fsS -o /dev/null http://127.0.0.1:8084/v1/outlet/status; then log "demo backend up"; exit 0; fi
  sleep 4
done
log "demo backend did not answer in time"; exit 1
