# Closing the Firebase cart database

The cart used to live in a Firebase Realtime Database. The code no longer writes
there — but **the data and the open rules are still sitting in Google's console**,
and no deploy changes that. This is the manual part, and the order matters.

## What is actually wrong

The storefront never authenticated to Firebase. There is no `AngularFireAuth`
anywhere in the old code, and the Flutter app's `cart_service.dart` writes straight
to `ref('cart').child(userId)` with no sign-in either. For the cart to have worked
at all, the rules must therefore be:

```json
{ "rules": { ".read": true, ".write": true } }
```

So **read is open** — confirmed by requesting a path that cannot hold data
(`/cart/__probe__.json` returns `null`, where a locked database returns
`{"error":"Permission denied"}`) — and **write is open too**, which is not a guess:
an unauthenticated browser was writing carts, so unauthenticated writes are
permitted. Anyone could read, change or wipe any shopper's basket.

Cart keys after sign-in are `String(user.id)` — sequential integers. There is
nothing to guess.

## THE ORDER MATTERS

**Do not lock the rules first.** The live site is still the old build: it still
writes carts to Firebase. Locking the rules before deploying breaks the cart for
every shopper on the site at that moment, and it fails silently — Firebase writes
reject, the page carries on, items quietly do not save.

```
1.  Deploy release-20261005-1520        <- storefront stops using Firebase
2.  Confirm a real cart works end to end on the live site
       add as a guest -> sign in -> items still there -> checkout
3.  THEN lock or delete Firebase        <- see below
```

## Step 3, option A — lock it (keeps the data, closes the door)

Firebase console -> Realtime Database -> Rules -> paste -> Publish:

```json
{
  "rules": {
    ".read": false,
    ".write": false
  }
}
```

Nothing in the deployed platform reads or writes this database any more, so false
is correct — this is not a tightening, it is switching off something unused.

## Step 3, option B — delete it (better)

Firebase console -> Realtime Database -> ⋮ -> Delete database. Or delete the whole
`kilakitu-4d4c4` project if nothing else uses it.

Preferred, because locked-but-present data is still data: it is one console
misclick from being readable again, and it keeps a third platform in a stack being
consolidated onto DigitalOcean.

**Before deleting the project**, check nothing else hangs off it — Analytics
(`measurementId: G-HF0BC58SCB`), Cloud Messaging, or Storage
(`kilakitu-4d4c4.appspot.com`). The cart was the only thing the web app used.

## The Flutter app (updated 26 October 2026)

The app's cart has moved to the engine (`lib/services/cart_service.dart` now calls
`/api/kilakitu/v1/cart`), so the app no longer depends on this database to work.

What still touches Firebase is `lib/services/legacy_cart_import.dart`: on first
launch after the update it reads `cart/<owner>` without authentication, imports
it into the server cart, and deletes the old copy. A locked or deleted database
makes it stop for good with nothing imported, which is harmless if the old app
never shipped (the Play listing for `com.kilakitu.app.app` returned 404, and no
signing keystore was in the repository). If an old version is live anywhere,
leave the database open until the update has been out for a release or two,
then lock it.

Steps 3 onward need console access to the `kilakitu-4d4c4` project. That access
has been lost, so recovering it (through the Google account that created the
project) comes first.
