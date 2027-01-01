# shellcheck shell=bash
# 게스트의 GPU 가 둘째 면(색)을 읽는지 (plane.c)
icd
timeout 200 /pt/plane 2>&1 | sed 's/^/PT|plane|/'
