#!/system/bin/sh
# Install Tigris as a privileged system app on a rooted Android TV.
# Run from a computer with:  adb push tigris.apk /data/local/tmp/ && adb shell sh install-privapp.sh
# Requires root (Magisk or adb root). Tested nowhere on real hardware yet: verify on your own device.
set -e
APK=/data/local/tmp/tigris.apk
DEST=/system/priv-app/Tigris
XML=privapp-permissions-tigris.xml

# Remount /system writable. On dynamic-partition devices use:  adb remount  (from the computer)
mount -o rw,remount /system 2>/dev/null || true

mkdir -p $DEST
cp $APK $DEST/Tigris.apk
chmod 644 $DEST/Tigris.apk
chown root:root $DEST/Tigris.apk

cp $XML /system/etc/permissions/$XML
chmod 644 /system/etc/permissions/$XML
chown root:root /system/etc/permissions/$XML

# Optional: remove the user-installed copy so only the system app remains.
# pm uninstall com.leslie.tvhome

echo "Installed. Reboot the TV now: reboot"
