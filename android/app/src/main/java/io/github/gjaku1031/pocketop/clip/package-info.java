/**
 * 클립보드 잇기 (#87): 폰 클립보드(ClipboardManager)를 가운데 두고 Ubuntu 데스크탑·문라이트 PC 와 텍스트를 주고받는다 (PC → 폰은 #394).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.clip.ClipRelay}: 무엇을 어디로 보낼지 (고리 막기·1 MiB 상한). 안드로이드 클래스 없음.</li>
 * <li>{@link io.github.gjaku1031.pocketop.clip.ClipboardHub}: ClipboardManager·컴포지터(GuiClient)·문라이트 스트림에 나른다.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.clip;
