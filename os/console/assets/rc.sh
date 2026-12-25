# X653C Console: interactive shell setup (mksh reads this through $ENV)
_n=0
# Ask the app to do something: a title sequence carrying this session's token.
_x() { _n=$((_n + 1)); printf '\033]0;x653c:%s:%s:%s\007' "$X_TOKEN" "$_n" "$*"; }
apps()  { _x "apps $*"; }
open()  { [ -n "$1" ] && _x "open $*" || echo "usage: open <app name>"; }
theme() { case $1 in red|green|blue) _x "theme $1";; *) echo "usage: theme red|green|blue";; esac; }
call()  { _x "dial $*"; }
list()  { grep -i -- "${*:-.}" "$HOME/.apps"; }
settings() { _x "settings"; }
sysinfo() {
	echo "kernel : $(uname -r)"
	echo "uptime :$(uptime | sed 's/,.*load/  load/')"
	awk '/^MemTotal/{t=$2} /^MemAvailable/{a=$2} END{printf "memory : %d of %d MB free\n", a/1024, t/1024}' /proc/meminfo
	df -h /data | awk 'NR==2{print "storage: " $4 " free of " $2}'
}
kali() {
	if [ $# -eq 0 ]; then su -c "sh $X_BIN/kali.sh"; return; fi
	_q=
	for _a in "$@"; do _q="$_q '$(printf %s "$_a" | sed "s/'/'\\\\''/g")'"; done
	su -c "sh $X_BIN/kali.sh $_q"
}
help() {
	cat <<'EOF'
 kali           Kali shell (root)
 kali <cmd>     run one Kali command
 su             Android root shell
 apps [text]    app drawer
 list [text]    app names
 open <name>    start an app
 call <number>  phone
 settings       Android settings
 sysinfo        memory, storage
 theme red|green|blue

Pinch: text size. Long-press: copy, paste.
EOF
}
_p=$(printf '\001'); _e=$(printf '\033'); _r=$(printf '\r')
PS1="$_p$_r$_p$_e[1;31m${_p}x653c$_p$_e[0m$_p:$_p$_e[1;34m$_p\${PWD##*/}$_p$_e[0m$_p$_p$_e[1;32m$_p\$ $_p$_e[0m$_p"
cd "$HOME"
printf '\033[1;31m X653C\033[1;34m CONSOLE\033[0m  type \033[1;32mhelp\033[0m or \033[1;32mkali\033[0m\n\n'
