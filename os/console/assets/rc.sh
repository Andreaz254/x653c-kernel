# MAKELI: interactive shell setup (mksh reads this through $ENV)
_n=0
PATH=/system/bin:/system/xbin:/vendor/bin:$X_BIN/bb:$X_BIN/k
export PATH
case $X_SETUP in '') export X_SETUP=1; (sh "$X_BIN/tools.sh" > /dev/null 2>&1 &);; esac
# Ask the app to do something: a title sequence carrying this session's token.
_x() { _n=$((_n + 1)); printf '\033]0;makeli:%s:%s:%s\007' "$X_TOKEN" "$_n" "$*"; }
apps()  { _x "apps $*"; }
open()  { [ -n "$1" ] && _x "open $*" || echo "usage: open <app name>"; }
float() { [ -n "$1" ] && _x "float $*" || echo "usage: float <app name>"; }
theme() { case $1 in red|green|blue|normal) _x "theme $1";; *) echo "usage: theme red|green|blue|normal";; esac; }
call()  { _x "dial $*"; }
list()  { grep -i -- "${*:-.}" "${X_BIN%/*}/home/.apps"; }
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
 nmap, hydra... Kali tools, by their name
 kali <cmd>     the same, for any command
 su             Android root shell
 apps [text]    app drawer
 list [text]    app names
 open <name>    start an app
 float <name>   start an app in a floating window
 call <number>  phone
 settings       Android settings
 sysinfo        memory, storage
 theme red|green|blue|normal
 keyboard: hold a key for its corner symbol, FN for F1-F12,
   tap SHIFT CTRL ALT FN twice to lock

Pinch: text size. Long-press: copy, paste.
EOF
}
_s=\$; [ "$(id -u)" = 0 ] && _s=\#
_p=$(printf '\001'); _e=$(printf '\033'); _r=$(printf '\r')
PS1="$_p$_r$_p$_e[1;31m${_p}makeli$_p$_e[0m$_p:$_p$_e[1;34m$_p\${PWD##*/}$_p$_e[0m$_p$_p$_e[1;32m$_p$_s $_p$_e[0m$_p"
[ -n "$X_CD" ] || { export X_CD=1; cd "$HOME"; }
printf '\033[1;31m MAKELI\033[1;34m OS\033[0m  type \033[1;32mhelp\033[0m or \033[1;32mkali\033[0m\n\n'
