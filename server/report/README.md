# 보고 서버

앱이 보내는 크래시 보고를 받아 30일 동안 둔다. 앱과의 약속은 [docs/report-api.md](../../docs/report-api.md).
파이썬 3.10 이상이면 되고 다른 패키지는 쓰지 않는다. 보고는 SQLite 파일 하나에 있다.

```bash
python3 server/report/report_server_test.py                              # 시험, 몇 초
python3 server/report/report_server.py --db /tmp/reports.db serve        # 이 기계에서 띄우기 (127.0.0.1:8722)
curl -i localhost:8722/healthz
```

## 들어온 보고 보기

읽는 공개 길은 없다. 서버에서 명령으로 본다. 서버가 도는 중에도 된다.

```bash
report() { sudo -u pocketop-report python3 -I /opt/pocketop-report/report_server.py --db /var/lib/pocketop-report/reports.db "$@"; }
report list                 # 새것부터: 번호, 받은 때, 종류, 앱 판, 기기, 스택의 첫 줄
report show <번호>          # 스택과 로그를 펴서. 터미널을 조종하는 글자는 바꿔 보인다
report show <번호> --raw    # 받은 JSON 그대로. 파일로 받을 때만 쓴다
report delete <번호>...
report delete $(report list --limit 1000 | awk '/쓰레기의 표시/ {print $1}')   # 여러 건을 한 번에
```

- `reports.db` 를 백업에 넣지 않는다. 넣으면 30일 뒤 지운다는 약속이 백업에서 깨진다.
- `list` 에 `(읽지 못함)` 으로 나오는 것은 깨졌거나 너무 깊이 겹친 보고다. 번호로 지운다.
- 모두 합쳐 512MB 가 차면 새 보고를 503 으로 거절한다 (`--max-total-mb`). 오래된 것을 밀어내지 않는 것은, 누가 쓰레기를 부어 진짜 보고를 지우지 못하게 하려는 것이다.

## 띄우기

여기까지는 밖에서 보이지 않는다. 저장소의 맨 위에서:

```bash
sudo useradd --system --no-create-home --shell /usr/sbin/nologin pocketop-report
sudo install -D -m 644 server/report/report_server.py /opt/pocketop-report/report_server.py
sudo install -m 644 server/report/deploy/journald@pocketop-report.conf /etc/systemd/     # 유닛보다 먼저
sudo install -m 644 server/report/deploy/pocketop-report.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now pocketop-report
curl -fsS 127.0.0.2:8722/healthz            # {"ok": true}
ss -ltn 'sport = :8722'                     # 127.0.0.2:8722 하나여야 한다
```

로그는 `sudo journalctl --namespace=pocketop-report` 로 본다. 이 저널만 따로 50MB 까지다. 요청은 한 줄씩 적지 않고 10분마다 종류별 수를 적는다.
`/var/log/syslog` 에 `요청:` 줄이 보이면 위의 저널 설정이 빠진 것이다.

새 판으로 바꿀 때는 `install` 로 `report_server.py` 를 다시 놓고 `sudo systemctl restart pocketop-report`.

## 밖에 잇기

Cloudflare Tunnel 을 쓴다. 이 기계에서 Cloudflare 로 나가는 연결뿐이라 **방화벽에 여는 포트가 없고** TLS 는 Cloudflare 가 맡는다.
토큰, 계정 번호, 터널 번호는 저장소에 적지 않는다. 토큰에는 계정의 Cloudflare Tunnel 편집과 그 zone 의 DNS 편집 권한이 있어야 한다.

**1. cloudflared 설치** (2025.4.0 이상)

```bash
sudo mkdir -p --mode=0755 /usr/share/keyrings
curl -fsSL https://pkg.cloudflare.com/cloudflare-main.gpg | sudo tee /usr/share/keyrings/cloudflare-main.gpg >/dev/null
echo 'deb [signed-by=/usr/share/keyrings/cloudflare-main.gpg] https://pkg.cloudflare.com/cloudflared any main' | sudo tee /etc/apt/sources.list.d/cloudflared.list
sudo apt-get update && sudo apt-get install cloudflared
cloudflared --version
```

**2. 터널 만들기.** 같은 셸에서 6번까지 한다. 토큰은 화면에 나오지 않고 파일로만 간다.

```bash
: "${CLOUDFLARE_API_TOKEN:?먼저 저장소 밖 파일에서 읽어 둔다}"
cf() { curl -fsS -H @<(printf 'Authorization: Bearer %s' "$CLOUDFLARE_API_TOKEN") "https://api.cloudflare.com/client/v4$1" "${@:2}"; }
HOST=report.maekr.cloud
ZONE_ID=$(cf "/zones?name=${HOST#*.}" | jq -er '.result[0].id')
ACCOUNT_ID=$(cf "/zones/$ZONE_ID" | jq -er .result.account.id)
TUNNEL_ID=$(cf "/accounts/$ACCOUNT_ID/cfd_tunnel" --json '{"name":"pocketop-report","config_src":"cloudflare"}' | jq -er .result.id)
sudo install -d -m 700 /etc/pocketop-report
sudo install -m 600 /dev/null /etc/pocketop-report/tunnel-token
cf "/accounts/$ACCOUNT_ID/cfd_tunnel/$TUNNEL_ID/token" | jq -erj .result | sudo tee /etc/pocketop-report/tunnel-token >/dev/null
```

첫 `cfd_tunnel` 에서 403 이 나면 토큰에 터널 권한이 없는 것이다.

**3. 터널이 보낼 곳 정하기.** 이 이름으로 온 것만 보고 서버로 간다.

```bash
cf "/accounts/$ACCOUNT_ID/cfd_tunnel/$TUNNEL_ID/configurations" -X PUT --json '{"config":{"ingress":[
  {"hostname":"report.maekr.cloud","service":"http://127.0.0.2:8722"},{"service":"http_status:404"}]}}' | jq .success
```

**4. 터널 켜기**

```bash
sudo install -m 644 server/report/deploy/pocketop-report-tunnel.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now pocketop-report-tunnel
cf "/accounts/$ACCOUNT_ID/cfd_tunnel/$TUNNEL_ID" | jq -r .result.status      # healthy
```

**5. DNS 를 더하기 전에 볼 것.** 아래의 제한은 root 로 깔 때 처음 켜진다. 하나라도 다르면 DNS 를 더하지 않는다.

```bash
# 로그가 따로 둔 저널에만 가는지: 앞은 "보고를 받는다" 줄이 나오고, 뒤는 0
sudo journalctl --namespace=pocketop-report --no-pager | grep '보고를 받는다'
sudo grep -ac '보고를 받는다' /var/log/syslog
# 제한 때문에 되풀이해 죽지 않는지: 둘 다 NRestarts=0, ActiveState=active. 띄우고 1분 뒤에 본다
systemctl show pocketop-report pocketop-report-tunnel -p Id -p NRestarts -p ActiveState
# 터널 유닛의 주소 제한이 듣는지: 같은 제한으로 보고 서버는 {"ok": true}, 127.0.0.1 의 ssh 는 SSH-2.0 으로 시작하는 인사말이 나오지 않아야 한다.
# 마지막 줄은 제한 없이 같은 곳에 붙어 본 것이라 인사말이 나와야 한다 (나오지 않으면 이 확인이 뜻이 없다)
limits=(-p "IPAddressAllow=127.0.0.2 127.0.0.53" -p IPAddressDeny=localhost)
sudo systemd-run --quiet --wait --pipe "${limits[@]}" curl -sS -m 3 http://127.0.0.2:8722/healthz
sudo systemd-run --quiet --wait --pipe "${limits[@]}" curl -sS -m 3 telnet://127.0.0.1:22
curl -s -m 3 telnet://127.0.0.1:22 </dev/null | head -c 20
```

**6. DNS 더하기. 이때부터 누구나 닿는다** (사람의 확인을 받고).

```bash
RECORD_ID=$(cf "/zones/$ZONE_ID/dns_records" --json "{\"type\":\"CNAME\",\"proxied\":true,\"name\":\"report.maekr.cloud\",\"content\":\"$TUNNEL_ID.cfargotunnel.com\"}" | jq -er .result.id)
echo "ZONE_ID=$ZONE_ID ACCOUNT_ID=$ACCOUNT_ID TUNNEL_ID=$TUNNEL_ID RECORD_ID=$RECORD_ID" | sudo tee /etc/pocketop-report/ids   # 되돌릴 때 쓴다
```

**7. 밖에서 확인**

```bash
u=https://report.maekr.cloud
curl -fsS $u/healthz
# 앱처럼 보내고 지우기: 201 과 번호, 그다음 204
id=$(sed -n '/^```json$/,/^```$/p' docs/report-api.md | sed '1d;$d' | gzip | curl -fsS -A 'Dalvik/2.1.0' -H 'Content-Type: application/json' -H 'Content-Encoding: gzip' --data-binary @- $u/v1/reports | jq -er .id); echo "$id"
curl -s -o /dev/null -w '%{http_code}\n' -X DELETE "$u/v1/reports/$id"
# 횟수 제한: 404 가 이어지다 429
for _ in $(seq 31); do curl -s -o /dev/null -w '%{http_code} ' -X DELETE $u/v1/reports/00000000000000000000000000; done; echo
```

- 429 가 나온 뒤 **다른 망**(폰의 데이터)에서 `DELETE` 가 404 면 손님마다 따로 세는 것이다. 거기서도 429 면 `--trust-proxy` 가 cloudflared 의 주소와 맞지 않아 모두를 한 손님으로 세고 있다.
- 앱에서만 403 이면 Cloudflare 의 Browser Integrity Check 가 막은 것일 수 있다 (처음부터 켜져 있고, 흔하지 않은 User-Agent 를 막는다). 이 호스트 이름에만 끄는 Configuration Rule 을 만든다.

**되돌리기.** 6번에서 적어 둔 번호의 레코드만 지운다. 이름으로 찾아 지우지 않는다: 같은 zone 을 다른 사이트가 함께 쓴다.

```bash
# CLOUDFLARE_API_TOKEN 과 cf 는 2번처럼
eval "$(sudo cat /etc/pocketop-report/ids)"
: "${RECORD_ID:?}" "${TUNNEL_ID:?}"
cf "/zones/$ZONE_ID/dns_records/$RECORD_ID" | jq -r .result.name        # report.maekr.cloud 인지 보고
cf "/zones/$ZONE_ID/dns_records/$RECORD_ID" -X DELETE | jq .success     # 이때부터 닿지 않는다
sudo systemctl disable --now pocketop-report-tunnel
cf "/accounts/$ACCOUNT_ID/cfd_tunnel/$TUNNEL_ID" -X DELETE | jq .success
sudo systemctl disable --now pocketop-report
sudo rm -r /var/lib/pocketop-report /etc/pocketop-report                # 받은 보고와 터널 토큰
```

## 손님의 주소

- 횟수를 셀 때 `CF-Connecting-IP` 를 쓴다. 이 머리글은 누구나 지어낼 수 있어서 **바로 붙은 상대가 `--trust-proxy` 의 주소일 때만** 믿고, 아니면 붙은 상대의 주소로 센다. 아무것도 주지 않으면 믿는 곳이 없다.
- `X-Forwarded-For` 는 보지 않는다. Cloudflare 가 손님이 보낸 값 뒤에 덧붙이므로 앞의 값은 지어낸 것일 수 있다.
- 주소는 메모리에만 한 시간 남짓 있다. 저장소와 로그에는 주소도 보고 번호도 적지 않는다.
- cloudflared 를 컨테이너나 다른 기계에 두면 `--trust-proxy` 와 `--listen` 을 그 주소로 바꾼다. 터널 유닛의 `IPAddressAllow` 도 함께. 8722 를 바깥 망에 열지 않는다.
- IPv6 는 /64 를 한 손님으로 세고, 보내기는 /48 을 합쳐 한 번 더 센다(두 배까지). 회선 하나가 모두의 한 시간 몫(300건)을 다 쓰지 못하게 하려는 것이다.
