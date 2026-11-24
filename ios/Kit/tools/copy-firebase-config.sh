#!/bin/sh
# Xcode build step: copies the app's Firebase config into the built app, never into the repo.
# Usage (a postBuildScripts entry in project.yml): sh "$SRCROOT/Kit/tools/copy-firebase-config.sh" <app folder name>
# Looks first in the app checkout at ios/Config/GoogleService-Info.plist (ignored by git; copy it from
# GoogleService-Info.example.plist in that folder and fill it from your own Firebase project), then in the private
# hybrid-kit repo (configs/<app>/GoogleService-Info.plist; HYBRID_KIT_CONFIGS points elsewhere). With neither the
# build still works, and the app shows the no model state.
set -eu
app="${1:?app folder name under configs}"
in_repo="${SRCROOT:?}/Config/GoogleService-Info.plist"
in_kit="${HYBRID_KIT_CONFIGS:-$HOME/projects/hybrid-kit/configs}/$app/GoogleService-Info.plist"
dest="${TARGET_BUILD_DIR:?}/${UNLOCALIZED_RESOURCES_FOLDER_PATH:?}"
if [ -f "$in_repo" ]; then
  cp "$in_repo" "$dest/GoogleService-Info.plist"
  echo "copy-firebase-config: copied the $app config from $in_repo"
elif [ -f "$in_kit" ]; then
  cp "$in_kit" "$dest/GoogleService-Info.plist"
  echo "copy-firebase-config: copied the $app config from $in_kit"
else
  rm -f "$dest/GoogleService-Info.plist"
  echo "warning: copy-firebase-config: no config for $app at $in_repo or $in_kit; the app shows the no model state"
fi
