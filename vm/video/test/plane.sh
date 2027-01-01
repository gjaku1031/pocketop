# shellcheck shell=bash
# 게스트의 GPU 가 둘째 면(색)을 읽는지 (plane.c). 하나라도 틀리거나 끝까지 가지 못하면 끝난 값이 0 이 아니다
icd
timeout 200 /pt/plane > /run/plane 2>&1; r=$?
sed 's/^/PT|plane-line|INFO|/' /run/plane
say plane "$([ $r = 0 ] && echo PASS || echo FAIL)" "끝난 값 $r, 맞는 것 $(grep -c PASS /run/plane), 틀린 것 $(grep -c FAIL /run/plane)"
