#!/usr/bin/env bash
# Gives the 15 products whose photo files were lost a real photograph again,
# for EVERY client (website, admin, and the published mobile app).
#
# The storefront already shows these photos by itself (a built-in map in
# media-url.pipe.ts). This makes it permanent in the data: the photo files
# are copied into the uploads directory under new names and each product's
# cover image is pointed at them. Nothing is deleted; the old filenames are
# written to a CSV first so the change can be undone.
#
# Run ON THE SERVER after the new storefront is deployed:
#   sudo bash restore-lost-photos.sh            # shows what it would do
#   sudo bash restore-lost-photos.sh --apply    # does it
set -euo pipefail
APPLY=${1:-}
DB=${DB:-$(sudo -u postgres psql -Atc "select datname from pg_database where datname ilike '%kilakitu%' order by pg_database_size(datname) desc limit 1")}
UPLOADS=${UPLOADS:-/var/lib/kilakitu/uploads}
PHOTOS=${PHOTOS:-/var/www/kilakitu/web/current/assets/img/product-fallbacks}
[ -d "$PHOTOS" ] || { echo "Photo folder not found: $PHOTOS (deploy the new storefront first)"; exit 1; }

# lost filename -> photo
MAP="1705419636445_imgu2.jpeg keyboard
1705420313159_imgu3.jpeg usb-hdmi
1706207255798_img1.svg mouse
1706207430615_img1.svg vga-switch
1706306661432_img1.svg vga-switch
1706358601215_img1.svg bluetooth-dongle
1706359167370_img2.svg bluetooth-dongle
1706359351388_img1.svg laptop
1706359910374_img1.svg vga-switch
1706362726253_img1.svg hard-drive-case
1706363124936_img1.svg keyboard
1706363993736_img1.svg headset
1706366139775_img2.svg card-reader
1706394272574_img1.svg desktop
1706394736079_img1.svg desktop"

q(){ sudo -u postgres psql -d "$DB" -Atc "$1"; }
UNDO="/var/backups/kilakitu/restore-lost-photos-undo-$(date +%Y%m%d-%H%M%S).csv"
[ "$APPLY" = "--apply" ] && { mkdir -p /var/backups/kilakitu; echo "product_id,old_coverimage" > "$UNDO"; }

while read -r lost photo; do
  [ -z "$lost" ] && continue
  ids=$(q "select id from tbl_product where coverimage = '$lost'")
  [ -z "$ids" ] && continue
  if [ -f "$UPLOADS/$lost" ]; then echo "  $lost exists again on disk - leaving it alone"; continue; fi
  newname="1789000000000_restored-$photo.png"
  for id in $ids; do
    name=$(q "select name from tbl_product where id=$id")
    if [ "$APPLY" = "--apply" ]; then
      [ -f "$UPLOADS/$newname" ] || install -m 644 "$PHOTOS/$photo.png" "$UPLOADS/$newname"
      echo "$id,$lost" >> "$UNDO"
      q "update tbl_product set coverimage = '$newname' where id = $id and coverimage = '$lost'" >/dev/null
      echo "  restored #$id $name -> $photo"
    else
      echo "  would restore #$id $name -> $photo.png"
    fi
  done
done <<< "$MAP"
[ "$APPLY" = "--apply" ] && echo "Done. Undo list: $UNDO" || echo "Nothing changed. Run with --apply to do it."
