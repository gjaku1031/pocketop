// 상류의 같은 이름 파일 대신 쓴다: 상류의 것은 libusb 의 머리 파일을 부른다 (stubs.cpp)
#pragma once
namespace libusb {
void usb_init();
}  // namespace libusb
