# Run by Cortex in non-login Bash, independently of T3 and user shell profiles.
# Only diagnostics performs a network lookup. Never source the guest's data files.
printf 'bash=%s\narch=%s\n' "${BASH_VERSION%%(*}" "$HOSTTYPE"
for file in /etc/os-release /usr/lib/os-release; do
    [[ -f $file && -r $file ]] || continue
    while IFS='=' read -r key value; do
        if [[ $key == PRETTY_NAME ]]; then
            printf 'release=%s\n' "$value"
            break 2
        fi
    done < "$file"
done
if [[ -f /etc/resolv.conf && -r /etc/resolv.conf ]]; then
    while read -r key address rest; do
        [[ $key == nameserver ]] && printf 'dns=%s\n' "$address"
    done < /etc/resolv.conf
fi
for path in /sdcard /storage /system /proc /sys; do
    # Android can deny a directory listing even when Bash's permission tests pass.
    # Force a directory lookup, skip sorting and keep names and errors out of the PTY.
    if /usr/bin/ls -1U -- "$path/" >/dev/null 2>&1; then
        printf 'accessible=%s\n' "$path"
    fi
done
if [[ $1 == diagnostics ]]; then
    if [[ -d $HOME/.shellcase/workspace && -r $HOME/.shellcase/workspace &&
          -w $HOME/.shellcase/workspace && -x $HOME/.shellcase/workspace ]]; then
        echo workspace=ok
    fi
    if /usr/bin/apt-get --version >/dev/null 2>&1 &&
       /usr/bin/dpkg-query -W bash >/dev/null 2>&1; then
        echo packages=ok
    fi
    if RES_OPTIONS='timeout:2 attempts:1' /usr/bin/getent ahosts ports.ubuntu.com >/dev/null 2>&1; then
        echo lookup=ok
    fi
    echo diagnostics=done
fi
echo ubuntu=done
