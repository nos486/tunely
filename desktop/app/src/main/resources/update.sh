# Puts a new Tunely in the place of the old one, once that has ended, and opens it. Installer.kt starts it.

# Closing the connections takes a moment.
n=0
while kill -0 "$TUNELY_PID" 2> /dev/null && [ $n -lt 300 ]; do
    sleep 0.2
    n=$((n + 1))
done
if kill -0 "$TUNELY_PID" 2> /dev/null; then
    [ "$TUNELY_KIND" = folder ] && rm -rf "$TUNELY_NEW"
    echo "Tunely did not end. Quit it and try again." > "$TUNELY_FAILED"
    exit 1
fi

if [ "$TUNELY_KIND" = deb ]; then
    said=$(pkexec dpkg -i "$TUNELY_NEW" 2>&1) || echo "The package was not installed. ($(echo "$said" | tail -n 1))" > "$TUNELY_FAILED"
else
    old="$TUNELY_APP-old"
    rm -rf "$old"
    if ! said=$(mv "$TUNELY_APP" "$old" 2>&1); then
        echo "The old version could not be moved. ($said)" > "$TUNELY_FAILED"
        rm -rf "$TUNELY_NEW"
    elif ! said=$(mv "$TUNELY_NEW" "$TUNELY_APP" 2>&1); then
        echo "The new version could not be put in place. ($said)" > "$TUNELY_FAILED"
        mv "$old" "$TUNELY_APP"
    else
        rm -rf "$old"
    fi
fi
"$TUNELY_PROGRAM" > /dev/null 2>&1 &
