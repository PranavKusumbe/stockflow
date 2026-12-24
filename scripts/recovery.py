"""Opt-in drill for a disposable verification stack only."""
import os, subprocess, time
from demo import account, api, healthy, run, sql, uuid, wait_for

if os.getenv("COMPOSE_PROJECT_NAME") != "sfverify":
    raise SystemExit("Use the isolated sfverify project")

def compose(*args):
    subprocess.run(["docker","compose",*args], check=True)

wait_for(healthy)
uid, admin = account("operator")
_, buyer = account("buyer")
sql(f"update users set admin=true where id={int(uid)}")
pid = api("products", dict(name="Recovery", sku=run, price=10, stock=1), admin, (201,))["id"]
replica = subprocess.check_output(["docker","compose","ps","-q","app"],text=True).splitlines()
assert len(replica) == 2
try:
    subprocess.run(["docker","stop",replica[0]],check=True)
    compose("stop","kafka")
    time.sleep(7)
    hold = api("reservations",dict(productId=pid,quantity=1),buyer,key=uuid.uuid4())
    order = api(f"reservations/{hold['id']}/checkout",{},buyer)["id"]
    assert api(f"orders/{order}/simulate-payment",dict(success=True),buyer)["status"] == "CONFIRMED"
    assert sql(f"select count(*) from outbox where order_id={order} and published_at is null") == "2"
    print("One app, Kafka offline, order confirmed, two unsent events")
finally:
    compose("start","kafka")
    compose("start","app")
wait_for(lambda: sql(f"select count(*) from outbox o join consumed_events c on c.event_id=o.id where order_id={order} and published_at is not null") == "2")
print("Both events recovered")

