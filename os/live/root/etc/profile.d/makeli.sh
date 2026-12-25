export PS1='\[\e[31m\]\u\[\e[34m\]@\h \[\e[32m\]\w # '
if [ -z "$MAKELI_HELLO" ]; then
	export MAKELI_HELLO=1
	. /etc/os-release
	printf '\e[31mMAKELI\e[34m live: \e[32m%s\n\n' "$PRETTY_NAME"
	echo "Changes are lost when you power off."
	echo "Memory card: /media/card (read-only)"
	echo "Try: htop, mc, nano, lsusb"
	echo "To leave: reboot or poweroff"
	echo
fi
