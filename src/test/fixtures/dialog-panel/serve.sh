#!/bin/bash
set -euo pipefail
pack=${1:?path to the panel ZIP}
root=$(mktemp -d)
web=$root/web
mkdir "$web"
cp "$pack" "$web/panel.zip"
cp "$pack" "$web/retry.zip"
mkdir -p "$root/other/assets/minecraft/items"
printf '%s\n' '{"pack":{"description":"Harbor marker","min_format":90,"max_format":9999}}' > "$root/other/pack.mcmeta"
printf '%s\n' '{"model":{"type":"minecraft:model","model":"minecraft:item/diamond"}}' > "$root/other/assets/minecraft/items/stick.json"
jar --create --file "$web/other.zip" --no-manifest -C "$root/other" .
cp "$web/other.zip" "$web/wrong.zip"
cp "$pack" "$web/merged.zip"
jar --update --file "$web/merged.zip" -C "$root/other" assets/minecraft
if command -v sha1sum >/dev/null; then
    sha1sum "$web"/*.zip
else
    shasum -a 1 "$web"/*.zip
fi
echo "Mirror PID $$"
exec jwebserver -b 127.0.0.1 -p 18715 -d "$web" -o info
