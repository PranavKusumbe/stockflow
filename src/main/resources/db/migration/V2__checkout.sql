alter table users add column admin boolean not null default false;

create table products (
 id bigserial primary key,
 sku varchar(64) unique not null,
 name varchar(150) not null,
 price numeric(12,2) not null check(price > 0),
 available bigint not null check(available >= 0),
 active boolean not null default true
);

create table reservations (
 id bigserial primary key,
 user_id bigint not null references users,
 product_id bigint not null references products,
 quantity integer not null check(quantity > 0),
 unit_price numeric(12,2) not null,
 status text not null check(status in ('ACTIVE','CANCELLED','EXPIRED','CHECKED_OUT')),
 expires_at timestamptz not null,
 request_key uuid not null,
 unique(user_id,request_key)
);
create index due_holds on reservations(expires_at) where status='ACTIVE';

create table orders (
 id bigserial primary key,
 reservation_id bigint unique not null references reservations,
 total numeric(22,2) not null,
 status text not null check(status in ('PENDING_PAYMENT','CONFIRMED','PAYMENT_FAILED','EXPIRED')),
 deadline timestamptz not null,
 created_at timestamptz not null default now()
);
create index due_orders on orders(deadline) where status='PENDING_PAYMENT';

create table outbox (
 id bigserial primary key,
 order_id bigint not null references orders,
 event_type text not null,
 created_at timestamptz not null default now(),
 published_at timestamptz,
 unique(order_id,event_type)
);
create index unsent on outbox(id) where published_at is null;
create table consumed_events (
 event_id bigint primary key references outbox,
 received_at timestamptz not null default now()
);
