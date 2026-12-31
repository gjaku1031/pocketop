// 상류의 머리 파일이 시험용 friend 선언 하나 때문에 googletest 를 찾는다. 시험은 짓지 않는다
#pragma once
#define FRIEND_TEST(suite, name)
