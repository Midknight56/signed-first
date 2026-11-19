#!/bin/sh
# Xcode build step, after copy-firebase-config.sh: Google sign in comes back to the app on the address
# REVERSED_CLIENT_ID from the copied GoogleService-Info.plist. This adds it to the built Info.plist, so the value is
# never in the repo. With no config, or a config with no Google sign in client, the build still works and Link Google
# fails quietly.
set -eu
dir="${TARGET_BUILD_DIR:?}/${UNLOCALIZED_RESOURCES_FOLDER_PATH:?}"
config="$dir/GoogleService-Info.plist"
info="${TARGET_BUILD_DIR:?}/${INFOPLIST_PATH:?}"
pb=/usr/libexec/PlistBuddy
scheme=""
[ -f "$config" ] && scheme=$($pb -c "Print :REVERSED_CLIENT_ID" "$config" 2>/dev/null || true)
$pb -c "Delete :CFBundleURLTypes" "$info" 2>/dev/null || true
if [ -n "$scheme" ]; then
  $pb -c "Add :CFBundleURLTypes array" -c "Add :CFBundleURLTypes:0 dict" \
    -c "Add :CFBundleURLTypes:0:CFBundleURLSchemes array" -c "Add :CFBundleURLTypes:0:CFBundleURLSchemes:0 string $scheme" "$info"
  echo "google-url-scheme: added"
else
  echo "warning: google-url-scheme: the config has no Google sign in client; Link Google cannot open"
fi
