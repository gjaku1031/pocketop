/**
 * 원격 통로 (docs/REMOTE.md, ADR-0070): 사람이 {@code pocketop remote open <Host>} 로 열면 폰의 우분투가 서버로 {@code ssh -R} 을 걸어,
 * 서버에서 폰의 {@code pocketop} 명령을 부르게 한다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.remote.RemoteTunnel}: 통로 하나의 상태, 통로 토큰, 시간 한도. 안드로이드 없이 돈다.</li>
 * <li>{@code command.RemoteCommands}: 명령 {@code remote open|close|status} 의 선언.</li>
 * <li>{@link io.github.gjaku1031.pocketop.remote.AndroidRemote}: 게스트의 {@code pocketop-remote} 를 띄우고 열린 동안 알림을 둔다.</li>
 * </ul>
 * 통로로 온 부름은 {@code command.CommandSocket} 이 입구 {@code REMOTE} 로 같은 명령 코어에 넘긴다: 등급과 폰 허용이 같다.
 */
package io.github.gjaku1031.pocketop.remote;
