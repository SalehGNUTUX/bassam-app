#!/usr/bin/env bash
# يضبط رقم الإصدار في كلّ المشروع من مكان واحد.
# الاستعمال: scripts/set-version.sh 2.0.1
set -euo pipefail
cd "$(dirname "$0")/.."
v="${1:?usage: $0 X.Y.Z}"
[[ "$v" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "الإصدار يجب أن يكون بصيغة X.Y.Z" >&2; exit 1; }
echo "$v" > VERSION
sed -i -E "0,/^version = \".*\"/s//version = \"$v\"/" desktop/src-tauri/Cargo.toml
sed -i -E "s/^(  \"version\": )\"[^\"]*\"/\1\"$v\"/" desktop/src-tauri/tauri.conf.json
echo "الإصدار الآن $v (أندرويد يقرؤه من VERSION تلقائياً)"
grep -n "^version" desktop/src-tauri/Cargo.toml
grep -n "\"version\"" desktop/src-tauri/tauri.conf.json
