# dash knows no colours in its prompt
if [ -n "$BASH_VERSION" ] || [ -e /etc/alpine-release ] || [ -e /etc/openwrt_release ]; then
	PS1='\[\033[31m\]\u\[\033[34m\]@\h \[\033[32m\]\w # '
fi
if [ -z "$MAKELI_HELLO" ]; then
	export MAKELI_HELLO=1
	printf '\033[31mMAKELI\033[34m live: \033[32m%s\n\n' "$(. /etc/os-release; echo "$PRETTY_NAME")"
	echo "Changes are lost when you power off."
	echo "Memory card: /media/card (read-only)"
	echo "Try: $(cat /usr/lib/makeli/try)"
	echo "To leave: reboot or poweroff"
	echo
fi
