# Parked: delivery confirmation code

Paused on 27 Sep 2026 so the website and apps could be finished and deployed
first. Nothing here is wired into the running engine.

## What it does

The customer is texted a six-digit code when their order is dispatched. The
rider cannot mark the order delivered without typing that code back. Only a
hash is stored, so nobody inside the business can read a code and confirm a
delivery from a desk. Five wrong tries lock the order; a manager overrides with
a written reason that is kept on the order.

It closes the gap where a rider marks an order delivered that never arrived -
and for pay-on-delivery, where the same click also asserts cash was collected.

## Files here

- `V8__delivery_confirmation_code.sql` - nine nullable columns on tbl_order plus
  an index for the rider's queue
- `DeliveryConfirmation.java` - issue, confirm, resend, override
- `Order.entity.fields.java.txt` - the fields to paste back into Order

## To bring it back

1. Move `V8__delivery_confirmation_code.sql` into
   `src/main/resources/db/migration/`. Renumber it if V8 is taken by then.
2. Move `DeliveryConfirmation.java` into `src/main/java/.../serviceimpl/`.
3. Paste the fields from `Order.entity.fields.java.txt` into `Order.java`.
4. Wire it into `OrderServiceImpl.updateFulfilment`: issue the code on the move
   to DISPATCHED, and refuse the move to DELIVERED while
   `deliveryconfirmedat` is null.
5. Add the endpoints and the rider screen in the admin.
6. Re-run `scripts/rehearse-upgrade.sh` and
   `deploy/verify-sql-on-live-pg.sh` - the migration changes tbl_order, so both
   gates apply again.

All three pieces move together. The entity fields without the migration stop
the engine starting; the service without the fields does not compile.
