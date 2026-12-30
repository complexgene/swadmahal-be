#!/usr/bin/env python3
"""
Keeps the demo restaurant alive: run every few minutes (swadmahal-demo-sim.timer).

- During opening hours, places a new made-up order now and then (dine-in or
  delivery) through the demo backend's normal API — so a partner app signed in
  to the demo gets the usual new-order popup, chime and KOT.
- Moves orders nobody has touched along, as staff and riders would: preparing
  after 10 min, ready after 20, served (dine-in) after 30; delivery orders get
  a demo rider, are picked up and delivered. Someone giving a demo can of
  course do all of this by hand in the app first.

Talks only to the demo backend on 127.0.0.1:8084 — never the real restaurant.
"""
import datetime as dt
import json
import math
import random
import urllib.error
import urllib.request

API = "http://127.0.0.1:8084/v1"
IST = dt.timezone(dt.timedelta(hours=5, minutes=30))
LAT, LNG = 22.8875596, 88.0001278
RIDERS = [(1, "Raju Sk", "9000020001"), (2, "Bikash Pal", "9000020002")]
NAMES = ["Aarav Sen", "Riya Das", "Sourav Roy", "Priya Ghosh", "Arjun Bose", "Ananya Paul", "Rahul Saha",
         "Sneha Dutta", "Vikram Mondal", "Pooja Banerjee"]
STREETS = ["Station Road", "College Para", "Temple Lane", "Netaji Sarani", "Bazar Road", "School Road"]
MAX_ACTIVE = 3        # never more than this many open orders from the simulator at once
NEW_ORDER_CHANCE = 0.45  # per run (every 3 min) → roughly one order every 6–7 minutes when quiet


def call(method, path, body=None):
    req = urllib.request.Request(API + path, method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            raw = r.read().decode()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        print(f"{method} {path} → {e.code} {e.read().decode()[:200]}")
        return None
    except Exception as e:  # demo backend restarting, etc.
        print(f"{method} {path} failed: {e}")
        return None


def age_minutes(order, now_utc):
    # The API gives order times in UTC ("2026-12-30 13:32:47"), as the partner app expects.
    raw = order.get("orderDate") or order.get("createdAt")
    if not raw:
        return 0
    t = dt.datetime.fromisoformat(str(raw).replace("Z", "")[:19])
    return (now_utc - t).total_seconds() / 60


def advance(now_utc):
    active = call("GET", "/orders/active") or []
    for o in active:
        oid, st = o.get("orderId"), o.get("orderStatus")
        online = (o.get("orderType") or "ONLINE") == "ONLINE"
        age = age_minutes(o, now_utc)
        if st in ("NEW", "PENDING") and age > 10:
            call("PATCH", f"/orders/{oid}/dine-in-status", {"status": "PREPARING"})
        elif st == "PREPARING" and age > 20:
            call("PATCH", f"/orders/{oid}/dine-in-status", {"status": "READY"})
        elif st == "READY" and not online and age > 30:
            call("PATCH", f"/orders/{oid}/dine-in-status", {"status": "SERVED"})
        elif st in ("READY", "ASSIGNED", "ACCEPTED") and online and age > 25:
            rid, name, phone = random.choice(RIDERS)
            call("POST", f"/orders/{oid}/status", {"status": "PICKED_UP", "riderId": rid, "riderName": name,
                                                   "riderPhone": phone})
        elif st == "PICKED_UP" and age > 40:
            rider = o.get("riderName") or RIDERS[0][1]
            rid = next((r[0] for r in RIDERS if r[1] == rider), RIDERS[0][0])
            call("POST", f"/orders/{oid}/status", {"status": "DELIVERED", "riderId": rid, "riderName": rider})
    return [o for o in active if o.get("orderStatus") not in ("SERVED", "DELIVERED", "CANCELLED")]


def place(now):
    online = random.random() < 0.45
    items = call("GET", "/menu/items" + ("" if online else "?channel=dinein")) or []
    if isinstance(items, dict):
        items = items.get("items", [])
    pool = [i for i in items if i.get("price") and not i.get("outOfStock")
            and (i.get("outlet") in (None, "swadmahal") or online)]
    if not pool:
        return
    lines, total = [], 0.0
    while total < 180 or len(lines) < 2:
        it = random.choice(pool)
        q = random.choice([1, 1, 2])
        price = float(it["price"])
        lines.append({"productId": str(it["id"]), "productName": it["name"], "quantity": q, "unitPrice": price,
                      "totalPrice": price * q, "deliveryType": "PARCEL" if online else "TABLE"})
        total += price * q
        if len(lines) >= 4:
            break
    if online:
        n = random.randint(0, 89)
        name = random.choice(NAMES)
        b, d = random.uniform(0, 2 * math.pi), random.choice([0.8, 1.5, 2, 3, 4])
        lat = LAT + d / 111.0 * math.cos(b)
        lng = LNG + d / (111.0 * math.cos(math.radians(LAT))) * math.sin(b)
        body = {"orderType": "ONLINE", "mobileNumber": f"90000{10000 + n:05d}", "customerName": name,
                "items": lines, "totalAmount": total, "paymentMethod": random.choice(["Cash on Delivery", "UPI"]),
                "deliveryAddress": f"{random.randint(1, 150)}, {random.choice(STREETS)}, Demo Town 712410",
                "deliveryLatitude": lat, "deliveryLongitude": lng,
                "instructions": random.choice([None, None, "Less spicy please", "Ring the bell twice"])}
    else:
        body = {"orderType": "DINE_IN", "mobileNumber": "WALK-IN", "items": lines, "totalAmount": total,
                "paymentMethod": "CASH", "tableNumber": random.randint(1, 10)}
    r = call("POST", "/orders/create", body)
    if r and r.get("orderId"):
        print(f"placed {'delivery' if online else 'dine-in'} order {r['orderId']} ₹{total:.0f}")


def main():
    now = dt.datetime.now(IST).replace(tzinfo=None)
    now_utc = dt.datetime.now(dt.timezone.utc).replace(tzinfo=None)
    open_now = call("GET", "/outlet/status") or {}
    still_open = advance(now_utc)
    minutes = now.hour * 60 + now.minute
    if open_now.get("open") and 11 * 60 <= minutes <= 22 * 60 + 40 \
            and len(still_open) < MAX_ACTIVE and random.random() < NEW_ORDER_CHANCE:
        place(now)


if __name__ == "__main__":
    main()
