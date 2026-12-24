"""Run against an isolated Compose deployment. Creates test users and products."""
from concurrent.futures import ThreadPoolExecutor
from urllib.request import Request, urlopen
from urllib.error import HTTPError
import json, os, secrets, subprocess, time, uuid

base = "http://127.0.0.1:" + os.getenv("HTTP_PORT", "8080")
run = uuid.uuid4().hex

def sql(statement):
    return subprocess.check_output(["docker", "compose", "exec", "-T", "postgres", "psql",
        "-U", "stockflow", "-d", "stockflow_db", "-At", "-v", "ON_ERROR_STOP=1", "-c", statement],
        text=True).strip()

def api(path, body=None, token="", expected=(200,), key=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if key:
        headers["Idempotency-Key"] = str(key)
    req = Request(base + "/api/" + path, None if body is None else json.dumps(body).encode(), headers)
    try:
        response = urlopen(req, timeout=15)
    except HTTPError as e:
        response = e
    with response:
        raw = response.read()
        assert response.status in expected, (path, response.status, raw[:400])
        return json.loads(raw) if response.status < 300 else response.status

def account(name):
    data = dict(name=name, email=name+run+"@example.com", password=secrets.token_hex(20))
    user = api("auth/register", data, expected=(201,))
    assert "password" not in str(user).lower()
    del data["name"]
    return user["id"], api("auth/login", data)["accessToken"]

def wait_for(check):
    for _ in range(100):
        if check():
            return
        time.sleep(1)
    raise AssertionError("Timed out waiting for background processing")

def healthy():
    try:
        return urlopen(base+"/actuator/health", timeout=3).status == 200
    except OSError:
        return False

if __name__ == "__main__":
    wait_for(lambda: healthy())
    uid, admin = account("admin")
    _, buyer = account("buyer")
    sql(f"update users set admin=true where id={int(uid)}")
    data = dict(name="Desk lamp", sku=run, price=12.50, stock=5)
    api("products", token="", expected=(401,))
    api("products", data, buyer, (403,))
    pid = api("products", data, admin, (201,))["id"]
    def stock():
        return api(f"products/{pid}", token=buyer)["available"]
    def reserve(key):
        return api("reservations", dict(productId=pid, quantity=1), buyer, (200,409), key)
    def action(r, name):
        return api(f"reservations/{r}/{name}", {}, buyer, (200,409))
    def pay(o, success):
        return api(f"orders/{o}/simulate-payment", dict(success=success), buyer)
    assert stock() == 5
    keys = [uuid.uuid4() for _ in range(20)]
    with ThreadPoolExecutor(20) as pool:
        results = list(pool.map(reserve, keys))
        holds = [x["id"] for x in results if x != 409]
        assert len(holds) == 5 and stock() == 0
        print("20 requests, 5 accepted, 15 conflicts, available 0")
        first_key = next(k for k, result in zip(keys, results) if result != 409)
        assert reserve(first_key)["id"] == holds[0]
        api(f"reservations/{holds[0]}", token=admin, expected=(404,))
        order = action(holds[0], "checkout")["id"]
        assert action(holds[0], "checkout")["id"] == order
        assert pay(order, True)["status"] == "CONFIRMED"
        assert pay(order, True)["status"] == "CONFIRMED"
        api(f"orders/{order}/simulate-payment", dict(success=False), buyer, (409,))
        failed = action(holds[1], "checkout")["id"]
        assert pay(failed, False)["status"] == "PAYMENT_FAILED"
        assert stock() == 1
        race = list(pool.map(lambda op: action(holds[2], op), ["checkout","cancel"]))
        assert race.count(409) == 1
        if race[0] != 409:
            pay(race[0]["id"], False)
        assert stock() == 2
        pending = action(holds[3], "checkout")["id"]
        sql(f"update orders set deadline=now() where id={pending}; update reservations set expires_at=now() where id={holds[4]}")
        wait_for(lambda: stock() == 4)
        wait_for(lambda: sql(f"select count(*) from outbox o join consumed_events c on c.event_id=o.id where order_id={order} and published_at is not null") == "2")
        print(f"Order {order} confirmed and both events consumed. Race, retries, ownership and expiry passed.")
        if os.getenv("RUN_K6"):
            subprocess.run(["docker","run","--rm","-i","--network",os.getenv("COMPOSE_PROJECT_NAME","stockflow")+"_default",
                "-e","TOKEN","-e",f"PRODUCT={pid}","grafana/k6:1.2.3","run","-"], env=dict(os.environ,TOKEN=buyer),
                stdin=open("load-tests/product-cache.js","rb"), check=True)


