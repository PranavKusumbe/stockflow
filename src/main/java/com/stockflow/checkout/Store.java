package com.stockflow.checkout;

import com.stockflow.common.exception.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.dao.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;

@RestController
@RequestMapping("/api")
public class Store {
    private final JdbcClient db;
    private final StringRedisTemplate cache;

    public Store(JdbcClient db, StringRedisTemplate cache) {
        this.db = db;
        this.cache = cache;
    }

    private long actor(Authentication auth, boolean admin) {
        long id = Long.parseLong(auth.getName());
        if (!db.sql("select admin from users where enabled and id=?").param(id)
                .query(Boolean.class).optional().map(role -> !admin || role).orElse(false))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return id;
    }

    private Map<String,Object> one(String sql, Object... args) {
        return db.sql(sql).params(args).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Resource not found"));
    }

    record Product(@NotBlank @Pattern(regexp="[A-Za-z0-9._-]{1,64}") String sku, @NotBlank @Size(max=150) String name,
                   @NotNull @Positive @Digits(integer=10,fraction=2) BigDecimal price, @PositiveOrZero int stock) {}
    record Quantity(@Positive int quantity) {}
    record Hold(@Positive long productId, @Positive int quantity) {}
    record Payment(@NotNull Boolean success) {}

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> create(Authentication auth, @Valid @RequestBody Product p) {
        actor(auth,true);
        try {
            return one("insert into products(sku,name,price,available) values(?,?,?,?) returning *",
                    p.sku().strip(),p.name().strip(),p.price(),p.stock());
        } catch (DuplicateKeyException e) {
            throw new ConflictException("SKU already exists");
        }
    }

    @PostMapping("/products/{id}/restock")
    public Map<String,Object> restock(Authentication auth, @PathVariable long id, @Valid @RequestBody Quantity q) {
        actor(auth,true);
        return one("update products set available=available+? where id=? returning *",q.quantity(),id);
    }

    @GetMapping("/products")
    public List<Map<String,Object>> products(Authentication auth, @RequestParam(defaultValue="0") long after) {
        actor(auth,false);
        return db.sql("select * from products where active and id>? order by id limit 50").param(after).query().listOfRows();
    }

    @GetMapping("/products/{id}")
    public Map<String,Object> product(Authentication auth, @PathVariable long id) {
        actor(auth,false);
        var result = new LinkedHashMap<>(one("select id,available from products where active and id=?",id));
        String key = "stockflow:catalog:" + id;
        String cached = null;
        try {
            cached = cache.opsForValue().get(key);
        } catch (DataAccessException ignored) { /* PostgreSQL fallback */ }
        if (cached == null) {
            var item = one("select sku,name,price from products where id=?",id);
            result.putAll(item);
            try {
                cache.opsForValue().set(key,item.get("price")+"\n"+item.get("sku")+"\n"+item.get("name"),Duration.ofMinutes(5));
            } catch (DataAccessException ignored) { /* Cache is optional */ }
        } else {
            String[] fields = cached.split("\n",3);
            result.put("price",new BigDecimal(fields[0]));
            result.put("sku",fields[1]);
            result.put("name",fields[2]);
        }
        return result;
    }

    @Transactional
    @PostMapping("/reservations")
    public Map<String,Object> reserve(Authentication auth, @Valid @RequestBody Hold h,
                                      @RequestHeader("Idempotency-Key") UUID key) {
        long user = actor(auth,false);
        // Serialize retries for this account before touching any product.
        one("select id from users where id=? for update",user);
        var previous = db.sql("select * from reservations where user_id=? and request_key=?")
                .params(user,key).query().listOfRows();
        if (!previous.isEmpty()) {
            var row = previous.getFirst();
            if (!row.get("product_id").equals(h.productId()) || !row.get("quantity").equals(h.quantity()))
                throw new ConflictException("Key reused for a different reservation");
            return row;
        }
        if (db.sql("update products set available=available-? where id=? and active and available>=?")
                .params(h.quantity(),h.productId(),h.quantity()).update()==0)
            throw new ConflictException("Stock unavailable");
        return one("""
                insert into reservations(user_id,product_id,quantity,unit_price,status,expires_at,request_key)
                select ?,id,?,price,'ACTIVE',clock_timestamp()+interval '10 minutes',? from products where id=?
                returning *
                """,user,h.quantity(),key,h.productId());
    }

    @GetMapping("/reservations/{id}")
    public Map<String,Object> reservation(Authentication auth,@PathVariable long id) {
        return one("select * from reservations where id=? and user_id=?",id,actor(auth,false));
    }

    @Transactional
    @PostMapping("/reservations/{id}/cancel")
    public Map<String,Object> cancel(Authentication auth,@PathVariable long id) {
        long user = actor(auth,false);
        var row = one("select * from reservations where id=? and user_id=? for update",id,user);
        if ("CANCELLED".equals(row.get("status"))) return row;
        if (db.sql("update reservations set status='CANCELLED' where id=? and status='ACTIVE' and expires_at>clock_timestamp()")
                .param(id).update()==0) throw new ConflictException("Reservation is no longer active");
        db.sql("update products set available=available+? where id=?").params(row.get("quantity"),row.get("product_id")).update();
        return reservation(auth,id);
    }

    @Transactional
    @PostMapping("/reservations/{id}/checkout")
    public Map<String,Object> checkout(Authentication auth,@PathVariable long id) {
        var row = one("select status from reservations where id=? and user_id=? for update",id,actor(auth,false));
        if ("CHECKED_OUT".equals(row.get("status"))) return one("select * from orders where reservation_id=?",id);
        if (db.sql("update reservations set status='CHECKED_OUT' where id=? and status='ACTIVE' and expires_at>clock_timestamp()")
                .param(id).update()==0) throw new ConflictException("Reservation is no longer active");
        var order = one("""
                insert into orders(reservation_id,total,status,deadline)
                select id,unit_price*quantity,'PENDING_PAYMENT',clock_timestamp()+interval '10 minutes'
                from reservations where id=? returning *
                """,id);
        db.sql("insert into outbox(order_id,event_type) values(?,'ORDER_CREATED')").param(order.get("id")).update();
        return order;
    }

    @GetMapping("/orders/{id}")
    public Map<String,Object> order(Authentication auth,@PathVariable long id) {
        return one("""
                select o.*,r.product_id,r.quantity from orders o join reservations r on r.id=o.reservation_id
                where o.id=? and r.user_id=?
                """,id,actor(auth,false));
    }

    @Transactional
    @PostMapping("/orders/{id}/simulate-payment")
    public Map<String,Object> pay(Authentication auth,@PathVariable long id,@Valid @RequestBody Payment payment) {
        var row = one("""
                select o.status,r.product_id,r.quantity from orders o join reservations r on r.id=o.reservation_id
                where o.id=? and r.user_id=? for update of o
                """,id,actor(auth,false));
        String status = payment.success() ? "CONFIRMED" : "PAYMENT_FAILED";
        if (status.equals(row.get("status"))) return order(auth,id);
        if (db.sql("update orders set status=? where id=? and status='PENDING_PAYMENT' and deadline>clock_timestamp()")
                .params(status,id).update()==0) throw new ConflictException("Payment already resolved or expired");
        if (!payment.success())
            db.sql("update products set available=available+? where id=?").params(row.get("quantity"),row.get("product_id")).update();
        db.sql("insert into outbox(order_id,event_type) values(?,?)").params(id,"ORDER_"+status).update();
        return order(auth,id);
    }
}
