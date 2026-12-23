# KansoTV & KansoRemote

ชุดระบบ **Custom Android TV Launcher + Mobile Remote (Android & iOS)** ที่ออกแบบมาเฉพาะสำหรับ **Smart TV / Android TV สเปกต่ำ** เพื่อลดการใช้ RAM/CPU/Storage ให้น้อยที่สุด และสั่งงานผ่านมือถือด้วยเสียงและ Trackpad ได้ลื่นไหลผ่าน Wi-Fi โดย **ไม่ต้อง Root หรือแก้ไข System Partition**

---

## โครงสร้างโปรเจกต์

| โมดูล | แพลตฟอร์ม | หน้าที่หลัก | ขนาด Binary (`Release`) | DEX Classes / Methods |
| :--- | :--- | :--- | :---: | :---: |
| [`app`](app) (`com.kanso.tv`) | Android TV | Minimal Home Launcher + On-Demand App Drawer + Ephemeral Input Bridge (`RemoteShellBridge`) | **57,323 B (56.0 KB)** (`classes.dex`: 48.2 KB) | **90 classes / 409 methods** |
| [`remote`](remote) (`com.kanso.remote`) | Android Mobile | แอปรีโมทมือถือ + คำสั่งเสียง 3D Orb + Dot-Matrix Trackpad & D-Pad + Auto-Discover TV | **186,581 B (182.2 KB)** (`classes.dex`: 63.9 KB) | **60 classes / 526 methods** |
| [`ios/KansoRemote`](ios/KansoRemote) (`com.kanso.remote.ios`) | iOS (16.0+) | แอปรีโมท SwiftUI ธีม Black • White • Red พร้อมฟีเจอร์ครบเทียบเท่าฝั่ง Android | Native Xcode App | Swift 5 / SwiftUI |

---

## ผลการวัดประสิทธิภาพจริง (Measured Benchmarks)

> **สภาพแวดล้อมการทดสอบ:** วัดบน Android Emulator `arm64-v8a` (API 37, 4 GB RAM, `swiftshader_indirect` GPU) ด้วย `dumpsys meminfo`, `dumpsys activity services`, `am start -W`, `dexdump` และสคริปต์จับเวลา `time.perf_counter()` จำนวน `N = 5` (Cold Launch) / `N = 10` (Key Latency)

### 1. เปรียบเทียบ Launcher เดิม vs KansoTV (`app-release.apk`)

| ตัวชี้วัด (Metric) | Launcher เดิม (`NexusLauncher`) | KansoTV (หน้า Home) | ผลต่างที่วัดได้ |
| :--- | :---: | :---: | :---: |
| **Total PSS RAM** | `72,489 KB` (**70.8 MB**) | `16,258 KB` (**15.9 MB**) | **ลดลง 77.6%** (ประหยัด **54.9 MB**) |
| **Java Heap** | `10,148 KB` (**9.9 MB**) | `1,248 KB` (**1.2 MB**) | **ลดลง 87.7%** (ใช้เพียง ~1/8) |
| **Native Heap** | `34,692 KB` (**33.9 MB**) | `9,024 KB` (**8.8 MB**) | **ลดลง 74.0%** |
| **Total RSS** | `222,960 KB` (**217.7 MB**) | `136,216 KB` (**133.0 MB**) | **ลดลง 38.9%** |
| **จำนวน Views ในหน้าจอ** | `479 Views` | `63 Views` | **ลดลง 86.8%** (น้อยกว่า **7.6 เท่า**) |
| **Background Services ที่ทำงานค้าง** | `2 Services` | `0 Services` | **ลดลง 100%** (ไม่มี Service ค้าง) |
| **Cold Launch Time (`N=5`)** | — | **Min 493 ms / Avg 695.8 ms / Max 881 ms** | `[613, 881, 493, 742, 750]` ms |

### 2. การจัดการหน่วยความจำแบบ On-Demand (`AppsDrawerController`)
- **Home Idle:** `16,258 KB` (**15.9 MB**, `63 Views`)
- **ขณะเปิด App Drawer (โหลดไอคอนเข้า `LruCache(28)`):** `131,445 KB` (**128.4 MB**, `147 Views`)
- **หลังปิด App Drawer (`releaseMemory()`):** `22,783 KB` (**22.2 MB**) — **คืน RAM กลับระบบทันที 108,662 KB (~106.1 MB / 82.7%)**

### 3. ความเร็วการส่งคำสั่งปุ่มรีโมท (`N=10` ครั้ง, `DPAD_DOWN`)

| วิธีส่งคำสั่ง | Min | Average | Max | ค่าที่วัดได้แต่ละครั้ง (ms) |
| :--- | :---: | :---: | :---: | :--- |
| **แบบเก่า:** เรียก Process ใหม่ทุกปุ่ม (`adb shell input keyevent 20`) | `30.9 ms` | **`73.3 ms`** | `178.7 ms` | `[93.8, 178.7, 128.3, 62.1, 72.2, 65.2, 30.9, 37.5, 32.7, 31.9]` |
| **แบบใหม่:** `RemoteShellBridge` Persistent Pipe + Async `InputManager` (`k 20` + `ping/PONG`) | `0.6 ms` | **`0.8 ms`** | `1.1 ms` | `[1.1, 0.9, 0.9, 0.7, 0.8, 0.6, 0.6, 0.8, 0.7, 0.6]` |
| **ผลต่าง Overhead ฝั่ง Target/Bridge** | — | **เร็วขึ้น 91.6 เท่า** | — | **ลด Latency ของการสร้าง Process ต่อปุ่มลง 98.9%** |

> *หมายเหตุ:* บนเครื่อง TV สเปกต่ำจริงผ่าน Wi-Fi การสั่ง `input keyevent` แบบเก่าต้องเปิด JVM/Process ใหม่ทุกครั้งจึงมีอาการหน่วงรวม ~2–3 วินาที/ปุ่ม ขณะที่ `RemoteShellBridge` เปิด `app_process` เพียงครั้งเดียวเมื่อเชื่อมต่อแล้วฉีดคีย์ผ่าน Pipe ที่ **~0.8 ms** ต่อคำสั่ง จึงตอบสนองแทบจะทันที

### 4. ประสิทธิภาพฝั่งแอปรีโมทมือถือ Android (`KansoRemote`)
- **APK Size:** `186,581 B` (**182.2 KB**) | **DEX:** `60 classes` / `526 methods`
- **Cold Launch Time (`N=5`):** **Min 284 ms / Avg 323.8 ms / Max 385 ms** (`[287, 385, 284, 293, 370]` ms)
- **Resting Memory:** Total PSS `17,813 KB` (**17.4 MB**) | Java Heap `1,412 KB` (**1.4 MB**) | Native Heap `10,808 KB` (**10.6 MB**) | `114 Views` | **`0` Background Services**

---

## สรุปการเปลี่ยนแปลงเชิงสถาปัตยกรรม (ของเก่า vs ของใหม่)

| หัวข้อ | ของเก่า | ของใหม่ (`KansoTV` + `KansoRemote`) |
| :--- | :--- | :--- |
| **หน้าหลักของทีวี** | โหลดไอคอนแอปทั้งหมด + นาฬิกา/วิดเจ็ต/ฟีดแนะนำ | แสดงเฉพาะปุ่มหลัก (**TV, YouTube, Settings, Browser, Apps**) + แอปปักหมุด ใช้ Vector ล้วน ตัดนาฬิกาที่ปลุก UI ออก |
| **การส่งคำสั่งจากมือถือ** | เปิด Process `input keyevent` ใหม่ทุกปุ่ม พิมพ์ค้นหายากผ่านรีโมททีวี | ใช้ Persistent Pipe (`RemoteShellBridge`) + **3D Voice Orb** (เสียงไทย/อังกฤษ) + **Dot-Matrix Trackpad & D-Pad** |
| **การเชื่อมต่อหลายเครื่อง** | ต้องกรอก/สแกน IP เองและค้างสถานะเมื่ออีกเครื่องเชื่อมต่อ | จำ IP ล่าสุด + Auto-Scan Subnet + จัดการสถานะเชื่อมต่อ (`TV พร้อม` / `เครื่องอื่นใช้อยู่`) รองรับทั้ง Android และ iOS |

---

## การ Build และทดสอบ

### Android (`KansoTV` & `KansoRemote`)
```bash
./gradlew :app:testDebugUnitTest :remote:testDebugUnitTest :app:assembleRelease :remote:assembleRelease
```

### iOS (`KansoRemote`)
เปิดไฟล์โปรเจกต์ `ios/KansoRemote.xcodeproj` ด้วย Xcode (iOS 16.0+) แล้วเลือก Device / Simulator เพื่อ Build & Run

---

## ข้อกำหนดความปลอดภัยและระบบ TV
- ไม่แก้ไข System Partition หรือ Firmware ของ TV
- ไม่ลบหรือปิด Launcher เดิมของเครื่อง สามารถสลับกลับไปใช้ Launcher เดิมได้ทุกเมื่อ
- `allowBackup="false"` และไม่จัดเก็บ Credential/Keystore ลงใน Repository
