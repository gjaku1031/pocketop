#!/bin/sh
# 패키지는 엔진이 깐다 (permissions.apt). 여기서는 LibreOffice 의 기본값, 글꼴 짝, 기본 앱을 놓는다. 셋 다 시스템 쪽이라 사용자가 고른 것이 이긴다
set -eu
registry=/usr/lib/libreoffice/share/registry
mkdir -p "$registry" /etc/fonts/conf.d /etc/xdg
cp etc/defaults.xcd "$registry/pocketop.xcd"
cp etc/fonts.conf /etc/fonts/conf.d/35-pocketop-libreoffice.conf
cp etc/mimeapps.list /etc/xdg/kde-mimeapps.list
