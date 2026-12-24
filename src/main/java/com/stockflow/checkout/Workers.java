package com.stockflow.checkout;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.concurrent.TimeUnit;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="stockflow.workers", matchIfMissing=true)
public class Workers {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String,String> kafka;

    public Workers(JdbcClient db, TransactionTemplate tx, KafkaTemplate<String,String> kafka) {
        this.db = db;
        this.tx = tx;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelay=3000)
    public void expire() {
        for (int i=0; i<100; i++) {
            int holds = db.sql("""
                    with due as (select id from reservations where status='ACTIVE' and expires_at<=now()
                        order by expires_at limit 1 for update skip locked),
                    released as (update reservations set status='EXPIRED' from due where reservations.id=due.id
                        returning product_id,quantity)
                    update products set available=available+quantity from released where products.id=product_id
                    """).update();
            int orders = db.sql("""
                    with due as (select id from orders where status='PENDING_PAYMENT' and deadline<=now()
                        order by deadline limit 1 for update skip locked),
                    released as (update orders set status='EXPIRED' from due where orders.id=due.id
                        returning orders.id,reservation_id),
                    events as (insert into outbox(order_id,event_type) select id,'ORDER_EXPIRED' from released)
                    update products p set available=available+r.quantity from released x
                    join reservations r on r.id=x.reservation_id where p.id=r.product_id
                    """).update();
            if (holds+orders==0) return;
        }
    }

    @Scheduled(fixedDelay=500)
    public void publish() {
        for (int i=0; i<50; i++) {
            Boolean sent = tx.execute(transaction -> {
                var rows = db.sql("""
                        select id,order_id,event_type from outbox e where published_at is null
                        and not exists (select 1 from outbox prior where prior.order_id=e.order_id
                            and prior.id<e.id and prior.published_at is null)
                        order by id limit 1 for update skip locked
                        """).query().listOfRows();
                if (rows.isEmpty()) return false;
                var event = rows.getFirst();
                String payload = """
                        {"id":%s,"orderId":%s,"type":"%s"}
                        """.formatted(event.get("id"),event.get("order_id"),event.get("event_type"));
                try {
                    kafka.send("stockflow.orders",event.get("order_id").toString(),payload).get(6,TimeUnit.SECONDS);
                } catch (Exception e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    throw new IllegalStateException("Publication deferred",e);
                }
                db.sql("update outbox set published_at=now() where id=?").param(event.get("id")).update();
                return true;
            });
            if (!Boolean.TRUE.equals(sent)) return;
        }
    }

    @KafkaListener(topics="stockflow.orders",groupId="stockflow-audit")
    public void consume(String payload) {
        db.sql("""
                insert into consumed_events(event_id)
                select (cast(? as jsonb)->>'id')::bigint on conflict do nothing
                """).param(payload).update();
    }
}
