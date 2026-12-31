/**
 * 우분투의 포트를 폰에서 연다 (docs/avf/DESIGN.md "폰의 앱과 우분투 사이의 네트워크").
 * 가상 머신은 폰 안쪽의 NAT 뒤에 있어, 앱이 폰에서 듣고 게스트의 relay 로 넘긴다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.net.PhonePorts}: 무엇을 열지 정한다. 안드로이드 없이 돈다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.net.Door}: 폰에서 듣는 포트 하나.</li>
 * <li>{@link io.github.gjaku1031.pocketop.net.SshCheck}: 바깥에 열 포트가 SSH 인지, 어떻게 로그인하는지. {@link io.github.gjaku1031.pocketop.net.Fresh} 가 그 물음을 묶는다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.net.Reach}: 밖에서 온 연결을 어느 네트워크에서 받을지.</li>
 * <li>{@link io.github.gjaku1031.pocketop.net.AndroidPorts}: 알림, 저장, 네트워크가 바뀐 것.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.net;
