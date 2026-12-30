#!/usr/bin/env python3
"""
Made-up history for the demo restaurant (database swadmahal_demo).

Reads the demo database's menu and settings (copied from the real restaurant by
reset_demo.sh) and prints SQL that fills ~90 days of activity: customers and
their addresses, dine-in and delivery orders with items and a status trail,
feedback, staff with attendance and salary entries, purchases, daily sales from
other channels, riders with their deliveries, earnings and payouts, app installs
and the order funnel.

Every person, phone number and address is invented: phones start with 90000,
names come from a fixed list. Nothing is read from the real restaurant's orders,
customers, staff or riders.

  python3 generate.py --db swadmahal_demo --days 90 | mariadb swadmahal_demo
"""
import argparse
import datetime as dt
import json
import math
import random
import subprocess
import uuid

IST = dt.timezone(dt.timedelta(hours=5, minutes=30))

FIRST = ["Aarav", "Riya", "Sourav", "Priya", "Arjun", "Ananya", "Rahul", "Sneha", "Vikram", "Pooja", "Amit", "Neha",
         "Rohan", "Isha", "Karan", "Tanya", "Suman", "Moumita", "Debashis", "Payel", "Abhijit", "Rimpa", "Sayan",
         "Shreya", "Kunal", "Ankita", "Subhajit", "Madhurima", "Rajib", "Tania", "Arnab", "Puja", "Sandip", "Dipika",
         "Manas", "Sohini", "Pritam", "Rupa", "Joy", "Mitali"]
LAST = ["Sen", "Das", "Roy", "Ghosh", "Bose", "Paul", "Saha", "Dutta", "Mondal", "Banerjee", "Chatterjee", "Mukherjee",
        "Sharma", "Gupta", "Singh", "Verma", "Nandi", "Pal", "Kar", "Biswas"]
STREETS = ["Station Road", "College Para", "Temple Lane", "Netaji Sarani", "Rail Colony", "Bazar Road",
           "School Road", "Park Street", "Lake View Road", "Hospital Road", "New Market Lane", "Canal Side"]
STAFF = [("Ramesh Das", 14000), ("Bapi Mondal", 12000), ("Sunita Paul", 10000), ("Gopal Saha", 11000),
         ("Mithu Roy", 9000), ("Tapas Ghosh", 13000)]
RIDERS = [("Raju Sk", "OFFLINE"), ("Bikash Pal", "OFFLINE"), ("Sujit Kar", "OFFLINE"), ("Ajay Nandi", "OFFLINE")]
PURCHASES = [("Vegetables", 300, 900), ("Chicken", 800, 2400), ("Grocery", 200, 1200), ("Milk & paneer", 250, 700),
             ("Fish", 400, 1500), ("Packaging", 150, 600), ("Mutton", 600, 2000), ("Rice & atta", 400, 1400)]
COMMENTS = ["Loved the food!", "Quick service, thank you", "Tasty and hot", "Will come again", "Biryani was great",
            "Good portion size", "Nice and clean place", "Friendly staff", "", "", "", ""]


def q(v):
    if v is None:
        return "NULL"
    if isinstance(v, bool):
        return "1" if v else "0"
    if isinstance(v, (int, float)):
        return repr(round(v, 2)) if isinstance(v, float) else str(v)
    if isinstance(v, dt.datetime):
        return "'" + v.strftime("%Y-%m-%d %H:%M:%S") + "'"
    if isinstance(v, dt.date):
        return "'" + v.isoformat() + "'"
    return "'" + str(v).replace("\\", "\\\\").replace("'", "''") + "'"


def query(db, sql):
    out = subprocess.run(["mariadb", db, "--batch", "--raw", "-N", "-e", sql], check=True,
                         capture_output=True, text=True).stdout
    return [line.split("\t") for line in out.splitlines() if line]


def num(s, d=0.0):
    try:
        return float(s) if s not in (None, "NULL", "") else d
    except ValueError:
        return d


class Out:
    def __init__(self):
        self.rows = {}

    def add(self, table, row):
        self.rows.setdefault(table, []).append(row)

    def emit(self):
        print("SET NAMES utf8mb4; SET FOREIGN_KEY_CHECKS=0;")
        for table, rows in self.rows.items():
            cols = list(dict.fromkeys(k for r in rows for k in r))  # every column any row sets
            for i in range(0, len(rows), 300):
                chunk = rows[i:i + 300]
                vals = ",\n".join("(" + ",".join(q(r.get(c)) for c in cols) + ")" for r in chunk)
                print(f"INSERT INTO {table} ({','.join(cols)}) VALUES\n{vals};")
        print("SET FOREIGN_KEY_CHECKS=1;")


def km_between(lat1, lon1, lat2, lon2):
    r = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", default="swadmahal_demo")
    ap.add_argument("--days", type=int, default=90)
    ap.add_argument("--lat", type=float, default=22.8875596)
    ap.add_argument("--lng", type=float, default=88.0001278)
    ap.add_argument("--seed", type=int, default=None)
    a = ap.parse_args()
    rnd = random.Random(a.seed)

    # ── Menu and settings (already copied into the demo database) ─────────
    menu = []
    for r in query(a.db, "SELECT id, name, base_price, COALESCE(online_price, base_price), COALESCE(cost_price, 0), "
                         "COALESCE(outlet_id, 'swadmahal'), available_dine_in, available_online, "
                         "COALESCE(packing_charge, 0) FROM menu_items WHERE active = 1 AND base_price > 0"):
        menu.append(dict(id=r[0], name=r[1], dine=num(r[2]), online=num(r[3]), cost=num(r[4]), outlet=r[5],
                         dinein=r[6] in ("1", "\x01"), onl=r[7] in ("1", "\x01"), packing=num(r[8])))
    cfg = dict(zip(["free_km", "per_km", "rider_base", "rider_base_km", "rider_per_km", "packaging", "platform"],
                   query(a.db, "SELECT COALESCE(delivery_free_km,0.5), COALESCE(delivery_per_km_rate,5), "
                               "COALESCE(rider_base_fee,30), COALESCE(rider_base_km,3.5), COALESCE(rider_per_km_rate,9), "
                               "COALESCE(packaging_charge_per_order,0), COALESCE(platform_fee,0) FROM menu_config LIMIT 1")[0]))
    cfg = {k: num(v) for k, v in cfg.items()}
    dine_menu = [m for m in menu if m["dinein"] and m["outlet"] == "swadmahal"] or menu
    online_menu = [m for m in menu if m["onl"]] or menu
    # Best-sellers: a few items get ordered far more often.
    weights = {m["id"]: rnd.choice([1, 1, 1, 2, 3, 6]) for m in menu}

    out = Out()
    now = dt.datetime.now(IST).replace(tzinfo=None)
    start = (now - dt.timedelta(days=a.days)).replace(hour=0, minute=0, second=0, microsecond=0)

    # ── Customers ──────────────────────────────────────────────────────────
    customers = []
    for i in range(90):
        name = f"{rnd.choice(FIRST)} {rnd.choice(LAST)}"
        phone = f"90000{10000 + i:05d}"
        bearing, dist = rnd.uniform(0, 2 * math.pi), rnd.choice([0.6, 1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8])
        lat = a.lat + dist / 111.0 * math.cos(bearing)
        lng = a.lng + dist / (111.0 * math.cos(math.radians(a.lat))) * math.sin(bearing)
        addr = f"{rnd.randint(1, 180)}, {rnd.choice(STREETS)}, Demo Town 712410"
        customers.append(dict(name=name, phone=phone, lat=lat, lng=lng, addr=addr, first=None,
                              platform=rnd.choice(["android"] * 7 + ["ios"] * 3), app=rnd.random() < 0.7))

    # ── Riders (shared rider tables, same database) ────────────────────────
    riders = []
    for i, (name, status) in enumerate(RIDERS, start=1):
        riders.append(dict(id=i, name=name, phone=f"90000200{i:02d}", status=status, earned=0.0))
    out_riders = riders

    order_seq = 0
    rider_order_id = 0
    earnings = []

    def order_id():
        return "ORD-" + uuid.UUID(int=rnd.getrandbits(128)).hex[:8].upper()

    def pick_items(pool, n):
        chosen = rnd.choices(pool, weights=[weights[m["id"]] for m in pool], k=n)
        lines = {}
        for m in chosen:
            lines.setdefault(m["id"], [m, 0])[1] += rnd.choice([1, 1, 1, 2])
        return list(lines.values())

    def events(oid, placed, chain, actor_last="PARTNER", detail=None):
        out.add("order_events", dict(order_id=oid, type="PLACED", actor="CUSTOMER" if actor_last == "RIDER" else "PARTNER",
                                     event_at=placed, from_status=None, to_status=chain[0][0], detail=detail))
        for (frm, _), (to, t) in zip(chain, chain[1:]):
            actor = "RIDER" if to in ("PICKED_UP", "DELIVERED") else "PARTNER"
            out.add("order_events", dict(order_id=oid, type="STATUS", actor=actor, event_at=t, from_status=frm,
                                         to_status=to, detail=None))

    day = start
    while day <= now:
        weekend = day.weekday() >= 5
        n_dine = rnd.randint(9, 16) + (4 if weekend else 0)
        n_online = rnd.randint(3, 8) + (2 if weekend else 0)
        # Slow start for the oldest weeks, growing towards today (the app is "catching on").
        growth = 0.55 + 0.45 * (day - start).days / max(1, a.days)
        n_online = max(1, round(n_online * growth))

        def when():
            hour = rnd.choices([12, 13, 14, 16, 18, 19, 20, 21, 22], weights=[3, 5, 3, 2, 3, 5, 6, 5, 2])[0]
            return day.replace(hour=hour, minute=rnd.randint(0, 59), second=rnd.randint(0, 59))

        # Dine-in
        for _ in range(n_dine):
            t = when()
            if t > now - dt.timedelta(minutes=40):
                continue
            order_seq += 1
            oid = order_id()
            c = rnd.choice(customers) if rnd.random() < 0.35 else None
            lines = pick_items(dine_menu, rnd.randint(1, 4))
            food = sum(m["dine"] * qn for m, qn in lines)
            table = rnd.choice([None, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10])
            t_prep, t_ready, t_served = t + dt.timedelta(minutes=2), t + dt.timedelta(minutes=rnd.randint(12, 25)), \
                t + dt.timedelta(minutes=rnd.randint(26, 40))
            out.add("orders", dict(order_id=oid, order_date=t, order_type="DINE_IN", order_status="SERVED",
                                   mobile_number=c["phone"] if c else "WALK-IN",
                                   customer_name=c["name"] if c else None, delivery_address="Dine-in",
                                   order_amount=food, payment_method=rnd.choice(["CASH", "CASH", "UPI", "UPI", "Card"]),
                                   table_number=table, rider_broadcast_sent=False, preparing_at=t_prep, savings=0.0,
                                   restaurant_name="Demo Restaurant"))
            for m, qn in lines:
                unit_cost = m["cost"] if m["cost"] > 0 else round(m["dine"] * 0.4, 2)
                out.add("order_items", dict(order_id=oid, product_id=m["id"], product_name=m["name"], quantity=qn,
                                            unit_price=m["dine"], total_price=m["dine"] * qn, item_status="SERVED",
                                            delivery_type="TABLE", unit_cost=unit_cost, total_cost=unit_cost * qn,
                                            unit_mrp=m["dine"], unit_packing=0.0, outlet_id=m["outlet"]))
            events(oid, t, [("NEW", t), ("PREPARING", t_prep), ("READY", t_ready), ("SERVED", t_served)],
                   detail=f"{sum(qn for _, qn in lines)} item(s) · ₹{food:.0f} · Table {table or '-'}")
            if c and rnd.random() < 0.45:
                out.add("feedback", dict(created_at=t_served + dt.timedelta(minutes=5), customer_name=c["name"],
                                         mobile_number=c["phone"], order_id=oid, table_number=table,
                                         service_rating=rnd.choice([4, 5, 5, 5]),
                                         atmosphere_rating=rnd.choice([None, 4, 5]),
                                         comment=rnd.choice(COMMENTS) or None,
                                         item_ratings=json.dumps([{"name": m["name"], "rating": rnd.choice([4, 5, 5])}
                                                                  for m, _ in lines], ensure_ascii=False)))

        # Delivery
        for _ in range(n_online):
            t = when()
            if t > now - dt.timedelta(minutes=70):
                continue
            c = rnd.choice(customers)
            first = c["first"] is None
            if first:
                c["first"] = t
            order_seq += 1
            oid = order_id()
            lines = pick_items(online_menu, rnd.randint(1, 4))
            food = sum(m["online"] * qn for m, qn in lines)
            km = round(km_between(a.lat, a.lng, c["lat"], c["lng"]) * 1.3, 2)  # road ≈ 1.3 × straight
            charge = 0.0 if km <= cfg["free_km"] else math.ceil(km - cfg["free_km"]) * cfg["per_km"]
            rider_fee = cfg["rider_base"] + max(0.0, km - cfg["rider_base_km"]) * cfg["rider_per_km"]
            promo, source, disc = None, None, 0.0
            if first and rnd.random() < 0.8:
                promo, disc = "WELCOME50", min(100.0, food * 0.5)
            elif rnd.random() < 0.35:
                for mn, off in ((499, 169), (349, 109), (299, 89), (249, 69), (199, 49)):
                    if food >= mn:
                        promo, source, disc = f"SWD{off}OFF{mn}", "LADDER", float(off)
                        break
            packing = cfg["packaging"] + sum(m["packing"] * qn for m, qn in lines)
            rider = rnd.choice(riders)
            t_prep = t + dt.timedelta(minutes=2)
            t_assign = t + dt.timedelta(minutes=rnd.randint(4, 10))
            t_ready = t + dt.timedelta(minutes=rnd.randint(14, 24))
            t_pick = t_ready + dt.timedelta(minutes=rnd.randint(1, 6))
            t_deliv = t_pick + dt.timedelta(minutes=int(6 + km * 3.5))
            out.add("orders", dict(order_id=oid, order_date=t, order_type="ONLINE", order_status="DELIVERED",
                                   mobile_number=c["phone"], customer_name=c["name"], delivery_address=c["addr"],
                                   delivery_latitude=c["lat"], delivery_longitude=c["lng"],
                                   order_amount=food - disc, payment_method=rnd.choice(["Cash on Delivery", "UPI", "UPI"]),
                                   delivery_fee=round(rider_fee, 2), delivery_charge=charge, delivery_distance_km=km,
                                   rider_id=rider["id"], rider_name=rider["name"], rider_phone=rider["phone"],
                                   assigned_at=t_assign, picked_up_at=t_pick, delivered_at=t_deliv, preparing_at=t_prep,
                                   rider_broadcast_sent=True, rider_broadcast_at=t_ready - dt.timedelta(minutes=3),
                                   promo_code=promo, promo_source=source, promo_discount=disc or None, savings=disc,
                                   packing_charge=packing, platform_fee=cfg["platform"],
                                   pickup_latitude=a.lat, pickup_longitude=a.lng, restaurant_name="Demo Restaurant",
                                   restaurant_address="Demo Restaurant, Demo Town"))
            for m, qn in lines:
                unit_cost = m["cost"] if m["cost"] > 0 else round(m["dine"] * 0.4, 2)
                out.add("order_items", dict(order_id=oid, product_id=m["id"], product_name=m["name"], quantity=qn,
                                            unit_price=m["online"], total_price=m["online"] * qn, item_status="SERVED",
                                            delivery_type="PARCEL", unit_cost=unit_cost, total_cost=unit_cost * qn,
                                            unit_mrp=m["online"], unit_packing=m["packing"], outlet_id=m["outlet"]))
            events(oid, t, [("PENDING", t), ("PREPARING", t_prep), ("READY", t_ready), ("PICKED_UP", t_pick),
                            ("DELIVERED", t_deliv)], actor_last="RIDER",
                   detail=f"{sum(qn for _, qn in lines)} item(s) · ₹{food - disc:.0f} · {km} km")
            # Rider side (rider backend stores UTC wall-clock times)
            rider_order_id += 1
            utc = lambda x: x - dt.timedelta(hours=5, minutes=30)
            out.add("rider_orders", dict(id=rider_order_id, swadmahal_order_id=oid, rider_id=rider["id"],
                                         status="DELIVERED", customer_name=c["name"], customer_phone=c["phone"],
                                         delivery_address=c["addr"][:250], delivery_fee=round(rider_fee, 2),
                                         delivery_latitude=c["lat"], delivery_longitude=c["lng"],
                                         order_amount=round(food - disc + charge, 2), pickup_latitude=a.lat,
                                         pickup_longitude=a.lng, restaurant_name="Demo Restaurant",
                                         restaurant_address="Demo Restaurant, Demo Town", created_at=utc(t_ready),
                                         assigned_at=utc(t_assign), accepted_at=utc(t_assign), picked_up_at=utc(t_pick),
                                         delivered_at=utc(t_deliv),
                                         customer_rating=rnd.choice([None, None, 5, 5, 4]), customer_rating_comment=None))
            earnings.append(dict(rider=rider["id"], ro=rider_order_id, amount=round(rider_fee, 2), date=t.date(),
                                 at=utc(t_deliv)))
            rider["earned"] += rider_fee

        # Staff calls from tables
        for _ in range(rnd.randint(0, 3)):
            t = when()
            if t < now:
                out.add("staff_calls", dict(called_at=t, message=rnd.choice(["Water please", "Bill please",
                                                                               "Need menu", "Call waiter"]),
                                            resolved=True, table_number=rnd.randint(1, 10)))
        # Purchases
        for name, lo, hi in rnd.sample(PURCHASES, rnd.randint(3, 5)):
            recent = (now.date() - day.date()).days < 6
            paid = not (recent and rnd.random() < 0.25)
            out.add("audit_purchases", dict(entry_date=day.date(), item_name=name,
                                            amount=float(rnd.randrange(lo, hi, 10)),
                                            created_at=day.replace(hour=10, minute=rnd.randint(0, 59)),
                                            note=None, paid=paid, paid_on=day.date() if paid else None))
        if day.weekday() == 0:
            out.add("audit_purchases", dict(entry_date=day.date(), item_name="Gas cylinder", amount=1850.0,
                                            created_at=day.replace(hour=11), note="2 cylinders", paid=True,
                                            paid_on=day.date()))
        # Sales from other channels, entered by staff each night
        if day.date() < now.date():
            for src, lo, hi, note in (("Zomato", 2500, 6500, "Zomato payout"), ("Swiggy", 1200, 3800, "Swiggy payout")):
                out.add("daily_sales", dict(entry_date=day.date(), revenue=float(rnd.randrange(lo, hi, 10)),
                                            source=src, note=note, submitted_by="Manager",
                                            created_at=day.replace(hour=23), updated_at=day.replace(hour=23)))
        # Funnel and installs
        visitors = rnd.randint(18, 40)
        for v in range(visitors):
            vid = uuid.UUID(int=rnd.getrandbits(128)).hex
            plat = rnd.choice(["android"] * 7 + ["ios"] * 3)
            t = when()
            if t > now:
                continue
            stages = ["APP_OPEN"] + (["MENU_BROWSE"] if rnd.random() < 0.8 else [])
            if len(stages) == 2 and rnd.random() < 0.42:
                stages.append("ADD_TO_CART")
                if rnd.random() < 0.5:
                    stages.append("CHECKOUT")
            for s in stages:
                out.add("funnel_events", dict(created_at=t, day=t.date(), platform=plat, stage=s, visitor_id=vid,
                                              phone=None))
        for _ in range(rnd.randint(1, 4)):
            t = when()
            if t < now:
                out.add("app_downloads", dict(downloaded_at=t, ip_address=f"10.0.{rnd.randint(0, 255)}.{rnd.randint(1, 254)}",
                                              user_agent="Mozilla/5.0 (Linux; Android 14)"))
        day += dt.timedelta(days=1)

    # Customers who ordered at least once, with their first order date; app users get a push token row.
    for c in customers:
        created = c["first"] or (start + dt.timedelta(days=rnd.randint(0, a.days - 1), hours=12))
        out.add("customers", dict(phone=c["phone"], name=c["name"], created_at=created, email=None,
                                  referral_code="D" + c["phone"][-6:]))
        out.add("customer_addresses", dict(mobile_number=c["phone"], title="Home", full_address=c["addr"],
                                           is_default=True, latitude=c["lat"], longitude=c["lng"]))
        if c["app"]:
            out.add("customer_fcm_tokens", dict(mobile_number=c["phone"], fcm_token="demo-" + c["phone"],
                                                platform=c["platform"], created_at=created, updated_at=created))

    # Staff: attendance every day, salary due on the 1st, advances now and then.
    for sid, (name, salary) in enumerate(STAFF, start=1):
        out.add("staff_members", dict(id=sid, name=name, monthly_salary=float(salary), active=True,
                                      created_at=start - dt.timedelta(days=30)))
        d = start
        while d.date() <= now.date():
            st = rnd.choices(["PRESENT", "ABSENT", "HALF_DAY"], weights=[90, 5, 5])[0]
            out.add("staff_attendance", dict(staff_id=sid, entry_date=d.date(), status=st, created_at=d.replace(hour=11)))
            if d.day == 1:
                out.add("staff_ledger_entries", dict(staff_id=sid, entry_date=d.date(), entry_type="DUE",
                                                     amount=float(salary), note="Monthly salary",
                                                     created_at=d.replace(hour=12)))
            if rnd.random() < 0.06:
                out.add("staff_ledger_entries", dict(staff_id=sid, entry_date=d.date(), entry_type="TAKEN",
                                                     amount=float(rnd.choice([500, 1000, 1500, 2000])), note="Advance",
                                                     created_at=d.replace(hour=20)))
            d += dt.timedelta(days=1)

    # Riders, weekly payouts (all but the current week), earnings linked to payouts.
    payout_id = 0
    for r in out_riders:
        mine = [e for e in earnings if e["rider"] == r["id"]]
        weeks = {}
        for e in mine:
            monday = e["date"] - dt.timedelta(days=e["date"].weekday())
            weeks.setdefault(monday, []).append(e)
        this_monday = now.date() - dt.timedelta(days=now.weekday())
        for monday, es in sorted(weeks.items()):
            pid = None
            if monday < this_monday:
                payout_id += 1
                pid = payout_id
                out.add("rider_payouts", dict(id=pid, rider_id=r["id"], amount=round(sum(e["amount"] for e in es), 2),
                                              deliveries=len(es), from_date=monday, to_date=monday + dt.timedelta(days=6),
                                              method=rnd.choice(["UPI", "CASH"]), note="Weekly payout",
                                              paid_at=dt.datetime.combine(monday + dt.timedelta(days=7), dt.time(11, 0))))
            for e in es:
                out.add("earnings_records", dict(rider_id=r["id"], order_id=e["ro"], amount=e["amount"],
                                                 earning_date=e["date"], recorded_at=e["at"], payout_id=pid))
        out.add("riders", dict(id=r["id"], name=r["name"], phone=r["phone"], status=r["status"],
                               total_earnings=round(r["earned"], 2), is_active=True, is_approved=True,
                               verification_status="APPROVED", created_at=start - dt.timedelta(days=20),
                               last_latitude=a.lat + rnd.uniform(-0.01, 0.01), last_longitude=a.lng + rnd.uniform(-0.01, 0.01),
                               location_updated_at=now - dt.timedelta(hours=5, minutes=30 + rnd.randint(1, 30)),
                               last_seen_at=now - dt.timedelta(hours=5, minutes=30 + rnd.randint(1, 30)),
                               fcm_token=None, email=f"rider{r['id']}@demo.example"))
    out.add("riders", dict(id=len(out_riders) + 1, name="Naba Biswas", phone="9000020099", status="OFFLINE",
                           total_earnings=0.0, is_active=True, is_approved=False, verification_status="PENDING",
                           created_at=now - dt.timedelta(days=1, hours=5, minutes=30), fcm_token=None,
                           email="rider-new@demo.example",
                           last_latitude=None, last_longitude=None, location_updated_at=None, last_seen_at=None))
    out.emit()


if __name__ == "__main__":
    main()
