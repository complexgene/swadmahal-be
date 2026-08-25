"""
Reads image URLs from ~/Downloads/Current_Menu.xlsx and PATCHes each menu item
via the live API. Run after deploying the new JAR that supports the image field.
"""
import openpyxl, json, urllib.request, urllib.error
from difflib import SequenceMatcher

# Load Excel
wb = openpyxl.load_workbook('/Users/santanunaskar/Downloads/Current_Menu.xlsx')
ws = wb.active
excel = {}
for row in ws.iter_rows(min_row=2, values_only=True):
    name, url = row[3], row[8]
    if name and url:
        excel[str(name).strip()] = str(url).strip()

# Fetch DB items
with urllib.request.urlopen('https://sastabazaarcafe.in/v1/menu/items') as r:
    db_items = json.load(r)

def sim(a, b):
    return SequenceMatcher(None, a.lower(), b.lower()).ratio()

# IDs with bad fuzzy matches — skip to avoid wrong images
SKIP_IDS = {
    '786635425',  # Chicken Manchow Soup  → would match Veg Manchow Soup image
    '771915535',  # Aloo Biryani with Chicken Kasha → would match Chicken Chaap image
    '778266664',  # Egg Biryani with Chicken Kasha  → would match Chicken Chaap image
    '786640213',  # Veg Mushroom Cheese Pizza       → would match Veg Mushroom Soup image
    '786640094',  # Cheese Onion Pizza              → would match SBZ Cheese Corn Pizza image
}

ok = skipped = 0
errors = []
for item in db_items:
    item_id = item['id']
    db_name = item['name']

    best_name = max(excel, key=lambda e: sim(db_name, e))
    score = sim(db_name, best_name)

    if score < 0.6 or item_id in SKIP_IDS:
        skipped += 1
        print(f"SKIP  {db_name!r}")
        continue

    url = excel[best_name]
    body = json.dumps({'image': url}).encode()
    req = urllib.request.Request(
        f'https://sastabazaarcafe.in/v1/menu/items/{item_id}',
        data=body,
        headers={'Content-Type': 'application/json'},
        method='PATCH'
    )
    try:
        with urllib.request.urlopen(req) as resp:
            ok += 1
            print(f"OK    {db_name!r}")
    except urllib.error.HTTPError as e:
        errors.append(f"{db_name}: HTTP {e.code}")
        print(f"ERROR {db_name}: HTTP {e.code}")
    except Exception as e:
        errors.append(f"{db_name}: {e}")
        print(f"ERROR {db_name}: {e}")

print(f"\nDone. Patched: {ok}, Skipped: {skipped}, Errors: {len(errors)}")
