#!/usr/bin/env sh

APP_HOME="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"

show_error() {
    if command -v zenity >/dev/null 2>&1; then
        zenity --error --title="GBanking" --text="$1"
    elif command -v kdialog >/dev/null 2>&1; then
        kdialog --error "$1" --title "GBanking"
    elif command -v xmessage >/dev/null 2>&1; then
        xmessage -center "$1"
    else
        printf '%s\n' "$1" >&2
    fi
}

if ! command -v java >/dev/null 2>&1; then
    show_error "Java 17 or newer is required. Install Java and start GBanking again."
    exit 1
fi

JAVA_MAJOR="$(java -version 2>&1 | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p' | head -n 1)"
if [ -z "$JAVA_MAJOR" ] || [ "$JAVA_MAJOR" -lt 17 ]; then
    show_error "Java 17 or newer is required. Install a compatible Java version and start GBanking again."
    exit 1
fi

case "${XDG_DATA_HOME:-}" in
    /*) data_home="$XDG_DATA_HOME" ;;
    *) data_home="$HOME/.local/share" ;;
esac
log_dir="$data_home/gbanking/logs"
if ! mkdir -p "$log_dir"; then
    show_error "Could not create the GBanking log directory: $log_dir"
    exit 1
fi

"$APP_HOME/bin/gbanking.sh" "$@" >>"$log_dir/launcher.log" 2>&1
status=$?
if [ "$status" -ne 0 ]; then
    show_error "GBanking could not start or exited with an error. See $log_dir/launcher.log."
fi
exit "$status"
