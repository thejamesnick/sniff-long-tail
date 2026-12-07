#!/bin/sh
# Creates Sniff's dApp Store signing key (run once, by you). You type the password; nobody else sees it.
# KEEP THE .jks FILE AND THE PASSWORD SAFE AND BACKED UP: without them you can never update Sniff on the dApp Store.
set -e
DIR="$HOME/sniff-keys"; KS="$DIR/sniff-release.jks"
PROPS="$(cd "$(dirname "$0")/../.." && pwd)/android/local.properties"
mkdir -p "$DIR"; chmod 700 "$DIR"
[ -f "$KS" ] && { echo "Already exists: $KS (not overwriting)"; exit 1; }

echo "Sniff release key. Choose a strong password (at least 8 characters). Typing is hidden."
while :; do
  printf "Password: "; stty -echo; read -r P1; stty echo; echo
  printf "Same password again: "; stty -echo; read -r P2; stty echo; echo
  [ "$P1" != "$P2" ] && { echo "They don't match, try again."; continue; }
  [ ${#P1} -lt 8 ] && { echo "Too short (8+ characters), try again."; continue; }
  break
done

SNIFF_KS_PASS="$P1" keytool -genkeypair -keystore "$KS" -alias sniff -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Sniff" -storepass:env SNIFF_KS_PASS -keypass:env SNIFF_KS_PASS >/dev/null 2>&1
chmod 600 "$KS"

# Save the signing settings in android/local.properties (git-ignored), replacing any old ones.
touch "$PROPS"
grep -v -E '^(store\.file|store\.password|key\.alias|key\.password)=' "$PROPS" > "$PROPS.tmp" || true
{ cat "$PROPS.tmp"; echo "store.file=$KS"; echo "store.password=$P1"; echo "key.alias=sniff"; echo "key.password=$P1"; } > "$PROPS"
rm -f "$PROPS.tmp"; chmod 600 "$PROPS"
unset P1 P2

echo
echo "Done. Key: $KS"
echo "Saved the signing settings in android/local.properties."
echo "NOW back up $KS and your password (password manager + an offline copy, e.g. USB stick)."
