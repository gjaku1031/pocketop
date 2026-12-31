// USB 가 없는 adb. 앱은 이 폰의 무선 디버깅에만 붙는다: USB 기기를 훑지 않고, libusb 를 들이지 않는다.
// 상류의 client/usb_linux.cpp·transport_usb.cpp·usb_libusb*.cpp·adbusb/ 자리에 든다. 서버는 ADB_USB=0 으로 띄우므로 불리지 않는다.
#include "client/adbusb/adb_usb_connection.h"
#include "client/usb_libusb_hotplug.h"
#include "client/usb.h"

void usb_init() { adb_notify_device_scan_complete(); }
void usb_cleanup() {}
void init_usb_transport(atransport*, usb_handle*) { LOG(FATAL) << "USB 없이 지은 adb"; }
bool is_libusb_enabled() { return false; }

namespace libadbusbconnection {
bool is_enabled() { return false; }
void init() {}
void cleanup() {}
bool is_known_device(const std::string&) { return false; }
}  // namespace libadbusbconnection

namespace libusb {
void usb_init() {}
}  // namespace libusb

// 안드로이드의 보안 사건 기록. NDK 의 liblog 에 없고, 이 폰의 셸만 쓰는 adb 에는 볼 일이 없다
extern "C" int __android_log_error_write(int, const char*, int32_t, const char*, uint32_t) { return 0; }
