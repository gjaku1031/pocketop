/**
 * 가상 머신 안 우분투의 데몬 {@code pocketop-relay} 와 말하는 앱 쪽. 규약은 {@code docs/avf/PROTOCOL.md}, 게스트 쪽은 {@code vm/relay/}.
 * 어떻게 붙는지({@link io.github.gjaku1031.pocketop.relay.RelayDialer})만 밖에서 받고, 폰에서는 vsock, 시험대에서는 TCP 다.
 * 안드로이드 API 를 쓰는 것은 {@link io.github.gjaku1031.pocketop.relay.FdLink} 하나라 나머지는 단위 시험으로 돈다.
 */
package io.github.gjaku1031.pocketop.relay;
