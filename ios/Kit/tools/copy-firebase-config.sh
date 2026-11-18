#!/bin/sh
# Xcode build step: copies the app's Firebase config into the built app, never into the repo.
# Usage (a postBuildScripts entry in project.yml): sh "$SRCROOT/Kit/tools/copy-firebase-config.sh" <app folder name>
# The configs live in the private hybrid-kit repo (configs/<app>/GoogleService-Info.plist); HYBRID_KIT_CONFIGS
# points elsewhere. With no file the build still works, and the app shows the no model state.
set -eu
app="${1:?app folder name under configs}"
src="${HYBRID_KIT_CONFIGS:-$HOME/projects/hybrid-kit/configs}/$app/GoogleService-Info.plist"
dest="${TARGET_BUILD_DIR:?}/${UNLOCALIZED_RESOURCES_FOLDER_PATH:?}"
if [ -f "$src" ]; then
  cp "$src" "$dest/GoogleService-Info.plist"
  echo "copy-firebase-config: copied the $app config"
else
  rm -f "$dest/GoogleService-Info.plist"
  echo "warning: copy-firebase-config: no config for $app; the app shows the no model state"
fi
