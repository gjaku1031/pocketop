#!/bin/sh
# 배치 파일은 엔진이 사본으로 되돌린다. 다시 깔면 배치를 또 놓도록 표시만 지운다
rm -f "$POCKETOP_EXT_STATE/placed"
