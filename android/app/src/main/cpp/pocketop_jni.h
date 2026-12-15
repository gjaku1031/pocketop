// JNI 함수 이름: Java_<패키지>_<클래스>_<메서드>. 패키지(밑줄로 이은 꼴)는 여기 한 곳에만 적는다.
#pragma once
#define POCKETOP_JNI_PACKAGE io_github_gjaku1031_pocketop
#define POCKETOP_JNI_JOIN(package, name) Java_##package##_##name
#define POCKETOP_JNI_NAME(package, name) POCKETOP_JNI_JOIN(package, name)
// 예: POCKETOP_JNI(vt_Pty_create)
#define POCKETOP_JNI(name) POCKETOP_JNI_NAME(POCKETOP_JNI_PACKAGE, name)
