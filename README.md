# KansoTV & KansoRemote

ชุดระบบ **Custom Android TV Launcher + Mobile Remote (Android & iOS)** ที่ออกแบบมาเฉพาะสำหรับ **Smart TV / Android TV สเปกต่ำ** เพื่อความเร็วระดับสูงสุด ใช้ RAM/CPU ต่ำมาก และสั่งงานผ่านมือถือด้วยเสียงและ Trackpad ได้ลื่นไหลผ่าน Wi-Fi โดย **ไม่ต้อง Root หรือแก้ไข System Partition**

---

## โครงสร้างโปรเจกต์

| โมดูล | แพลตฟอร์ม | หน้าที่หลัก | ขนาด Build |
| :--- | :--- | :--- | :--- |
| [`app`](app) (`com.kanso.tv`) | Android TV | Minimal Home Launcher + On-Demand App Drawer + Ephemeral Input Bridge (`RemoteShellBridge`) | **56 KB** (`app-release.apk`) |
| [`remote`](remote) (`com.kanso.remote`) | Android Mobile | แอปรีโมทมือถือ + คำสั่งเสียง 3D Orb + Dot-Matrix Trackpad & D-Pad + Auto-Discover TV | **182 KB** (`remote-release.apk`) |
| [`ios/KansoRemote`](ios/KansoRemote) (`com.kanso.remote.ios`) | iOS (16.0+) | แอปรีโมท SwiftUI ธีม Black • White • Red พร้อมฟีเจอร์ครบเทียบเท่าฝั่ง Android | Native Xcode App |

---

## เปรียบเทียบ: ของเก่า vs ของใหม่ (เมื่อมี KansoTV + KansoRemote)

### 1. ฝั่ง Android TV (Launcher & System Overhead)

| หัวข้อ | ระบบเดิม / Launcher ทั่วไป | KansoTV (ของใหม่) | ผลลัพธ์ด้านประสิทธิภาพ |
| :--- | :--- | :--- | :--- |
| **Framework & Dependencies** | ใช้ Leanback / Compose / UI Library ขนาดใหญ่ พร้อมแบนเนอร์แนะนำคอนเทนต์ | ใช้ **Native Android `Activity` & Framework Views ล้วน** (`minSdk 21`, ไม่มี AndroidX/Compose, `buildConfig=false`) | ขนาด APK เหลือเพียง **56 KB** ลดเวลาโหลดและใช้ RAM น้อยที่สุด |
| **หน้าจอหลัก (Home Screen)** | โหลดไอคอนแอปทั้งหมดล่วงหน้า + วิดเจ็ต + นาฬิกา Tick ทุกนาที + Ads Feed | แสดงเฉพาะปุ่มหลัก (**TV, YouTube, Settings, Browser, Apps**) + แถบแอปปักหมุด ใช้ **Vector Drawables** ล้วนและไม่มีตัวนับเวลา | ไม่ปลุก CPU เป็นระยะ, เปิดหน้า Home ได้ทันทีและเฟรมนิ่งบนทีวีสเปกต่ำ |
| **App Drawer (รายการแอป)** | เก็บ List และ Bitmap ไอคอนทั้งหมดค้างใน Memory ตลอดเวลา | **On-Demand**: โหลดผ่าน `AppsDrawerController` เฉพาะตอนกดเปิด และเคลียร์ `LruCache(28)` + รายการแอปทันทีใน `onStop()` / `onTrimMemory()` | คืน RAM ทันทีที่สลับไปดู TV หรือ YouTube |
| **Background Services** | มักมี Service / Job / Network Polling ค้างตลอด | **Zero Background Services**: ฟังสถานะเน็ตเฉพาะตอนหน้าจอ Active (`onStart()` / `onStop()`) | ไม่มี Service แย่งทรัพยากรเครื่องขณะดูทีวีหรือ YouTube |

### 2. ฝั่งการควบคุมระยะไกล (Remote & Voice Input)

| หัวข้อ | การคุมผ่านรีโมทเดิม / ADB ปกติ | KansoRemote + `RemoteShellBridge` (ของใหม่) | ผลลัพธ์ด้านประสิทธิภาพและการใช้งาน |
| :--- | :--- | :--- | :--- |
| **ความหน่วงในการกดปุ่ม** | รีโมท IR/Bluetooth เดิมพิมพ์ค้นหายาก / ถ้าส่ง `adb shell input keyevent` ทีละครั้งจะรอเปิด Process ใหม่ทุกปุ่ม (~2–3 วินาที/ครั้ง) | เปิด Persistent Bridge ผ่าน `app_process` (`RemoteShellBridge`) รับคำสั่ง `k <keycode>` ผ่าน Pipe แล้วเรียก `InputManager.injectInputEvent(..., 0)` แบบ Async และปิดตัวทันทีเมื่อตัดการเชื่อมต่อ | **กดแล้วไปทันที** ลดการสร้าง Process ซ้ำซ้อนและไม่ทิ้ง Background Process บน TV |
| **การค้นหาและสั่งงาน** | ต้องจิ้มคีย์บอร์ดบนหน้าจอ TV ทีละตัวอักษร | สั่งการด้วยเสียงภาษาไทย/อังกฤษผ่าน **3D Voice Orb**, ปัด **Dot-Matrix Trackpad**, หรือพิมพ์ค้นหา YouTube จากมือถือส่งตรงเข้า TV | ลดขั้นตอนเหลือ 1 แตะ เช่น พูด `"ดูทีวี"`, `"เปิดยูทูบ"`, `"ค้นหา เพลงชิลล์"`, `"เพิ่มเสียง"` |
| **การเชื่อมต่อหลายเครื่อง** | ต้องกรอก IP หรือสแกนหาเองทุกครั้ง | จำ IP ล่าสุด + Auto-Scan Subnet และจัดการสถานะการจับคู่ ADB RSA-2048 อัตโนมัติ พร้อมแจ้งสถานะ `TV พร้อม` / `เครื่องอื่นใช้อยู่` ชัดเจน | สลับใช้งานจากมือถือหลายเครื่อง (Android & iOS) ได้สะดวก |

---

## สถาปัตยกรรมระบบ

```text
[ Android / iOS Mobile App (KansoRemote) ]
   ├── Voice (Speech Recognition + VoiceCommandParser)
   ├── Dot-Matrix Trackpad & Anodized D-Pad
   └── Native ADBv2 TCP + RSA-2048 Client (Port 5555)
              │
              │  Wi-Fi (Local Network)
              ▼
[ Android TV (KansoTV) ]
   ├── MainActivity (Ultra-Light Vector Home Launcher)
   ├── AppsDrawerController (On-Demand Grid + Auto Memory Release)
   └── RemoteShellBridge (On-Demand app_process stdin -> Async InputManager)
```

---

## การ Build และทดสอบ

### Android (`KansoTV` & `KansoRemote`)
```bash
# Build Release APKs + Run Unit Tests
./gradlew :app:testDebugUnitTest :remote:testDebugUnitTest :app:assembleRelease :remote:assembleRelease
```

### iOS (`KansoRemote`)
เปิดไฟล์โปรเจกต์ `ios/KansoRemote.xcodeproj` ด้วย Xcode (iOS 16.0+) แล้วเลือก Device / Simulator เพื่อ Build & Run

---

## ข้อกำหนดความปลอดภัยและระบบ TV
- ไม่แก้ไข System Partition หรือ Firmware ของ TV
- ไม่ลบหรือปิด Launcher เดิมของเครื่อง สามารถสลับกลับไปใช้ Launcher เดิมได้ทุกเมื่อ
- `allowBackup="false"` และไม่จัดเก็บ Credential/Keystore ลงใน Repository
