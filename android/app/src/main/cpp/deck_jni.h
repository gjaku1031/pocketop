// JNI 함수 이름: Java_<패키지>_<클래스>_<메서드>. 패키지(밑줄로 이은 꼴)는 여기 한 곳에만 적는다.
#pragma once
#define DECK_JNI_PACKAGE io_github_gjaku1031_pocketop
#define DECK_JNI_JOIN(package, name) Java_##package##_##name
#define DECK_JNI_NAME(package, name) DECK_JNI_JOIN(package, name)
// 예: DECK_JNI(vt_Pty_create)
#define DECK_JNI(name) DECK_JNI_NAME(DECK_JNI_PACKAGE, name)
