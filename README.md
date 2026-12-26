# KansoTV & KansoRemote

ชุดระบบ **Custom Android TV Launcher + Mobile Remote (Android & iOS)** ที่ออกแบบมาเฉพาะสำหรับ **Smart TV / Android TV สเปกต่ำ (เช่น 1 GB RAM)** เพื่อลดการใช้ RAM/CPU/Storage ให้น้อยที่สุด และสั่งงานผ่านมือถือด้วยเสียงและ Trackpad ได้ลื่นไหลผ่าน Wi-Fi โดย **ไม่ต้อง Root หรือแก้ไข System Partition**

---

## โครงสร้างโปรเจกต์

| โมดูล | แพลตฟอร์ม | หน้าที่หลัก | ขนาด Binary (`Release`) | DEX Classes / Methods |
| :--- | :--- | :--- | :---: | :---: |
| [`app`](app) (`com.kanso.tv`) | Android TV | Minimal Home Launcher + On-Demand App Drawer + Ephemeral Input Bridge (`RemoteShellBridge`) | **57,323 B (56.0 KB)** (`classes.dex`: 48.2 KB) | **90 classes / 409 methods** |
| [`remote`](remote) (`com.kanso.remote`) | Android Mobile | แอปรีโมทมือถือ + คำสั่งเสียง 3D Orb + Dot-Matrix Trackpad & D-Pad + Boost / Restart YouTube | **188,516 B (184.1 KB)** | **61 classes / 530 methods** |
| [`ios/KansoRemote`](ios/KansoRemote) (`com.kanso.remote.ios`) | iOS (16.0+) | แอปรีโมท SwiftUI ธีม Black • White • Red พร้อมฟีเจอร์ครบเทียบเท่าฝั่ง Android | Native Xcode App | Swift 5 / SwiftUI |

---

## การอัปเดตล่าสุดช่วยเพิ่มประสิทธิภาพด้านไหนบ้าง?

1. **ความเร็วการกดปุ่มรีโมทผ่าน Wi-Fi เร็วขึ้น `152.6 เท่า` (ลด Latency ลง `99.3%` บนเครื่อง TV จริง):**
   - แก้บั๊กใน `AdbTcpClient.kt` และ `AdbTcpClient.swift` ที่เดิมเปิดสตรีม `"shell:\u0000"` แบบ Interactive PTY แล้วตัว Shell สะท้อนคำสั่ง `echo NO_BRIDGE` กลับมา ทำให้ตัวเช็ก `contains("NO_BRIDGE")` ปิด `RemoteShellBridge` ทิ้งและตกกลับไปใช้ `input keyevent` (หน่วง `~1.56s–3s`)
   - เปลี่ยนเป็นเปิดสตรีม Non-Interactive `"shell:<command>\u0000"` ตรง + ตรวจจับข้อความตอบกลับแบบตรงทั้งบรรทัด (`== "READY"`) + รวม Packet เมื่อกดซ้ำ (`repeat > 1`)
2. **เพิ่ม RAM ว่างบนเครื่อง TV จริง (`1 GB RAM`) ขึ้น `+52.5%` พ้นสถานะ `status critical`:**
   - ตรวจพบแอปโรงงาน/โซเชียลรันค้างเบื้องหลังบนทีวีจริง (`Instagram 45.8 MB`, `Facebook Lite 13.6 MB`, `EShare/AirPlay/EDLNA 32.9 MB`, `Zeasn Store 31.8 MB`) จึงถอนสำหรับ User 0 / ปิดการทำงานเบื้องหลัง ทำให้ `Free RAM` เพิ่มจาก `192.6 MB` (`status critical`) เป็น `293.8 MB` (`status low`) และตัว `KansoTV` เองกิน RAM บนเครื่องจริงเพียง **`11,717 KB` (~11.4 MB)**
3. **คุมการค้างตอนเปิด YouTube จากมือถือได้ทันที (`⚡ ล้าง RAM` + `↻ รีสตาร์ท` YouTube):**
   - เพิ่มปุ่ม **`⚡ ล้าง RAM`** และ **`↻ รีสตาร์ท`** ในการ์ด YouTube รวมถึงคำสั่งเสียง (`"ล้างแรม"`, `"รีสตาร์ทยูทูบ"`) ทั้งฝั่ง Android และ iOS เพื่อปิดแอปหนัก/คืน Video Decoder ก่อนเปิด YouTube
4. **UI/UX & Responsive ครบทุกหน้าจอทั้ง Android และ iOS:**
   - ปรับ Layout ธีม **ดำ • ขาว • แดง** ให้แสดงครบทุกส่วนใน 1 หน้าจอทั้งมือถือจอเล็กและจอใหญ่ พร้อม Animation 3D Voice Orb, Equalizer, Tactile Button Scale และสลับโหมด `Trackpad ↔ D-Pad` ลื่นไหล

---

## ผลการวัดประสิทธิภาพจริง (Measured Benchmarks)

### A. วัดบนเครื่อง TV จริงผ่าน Wi-Fi (`RealtekATV rtd284x`, Android `7.1.1`, `1 GB RAM`)

#### 1. ความเร็วการส่งคำสั่งปุ่มรีโมทผ่าน Wi-Fi (เทียบก่อน-หลังแก้ Fast Bridge)

| สถานะการทำงาน | Min | Average | Max | ค่าที่วัดได้แต่ละครั้ง (ms) |
| :--- | :---: | :---: | :---: | :--- |
| **ก่อนแก้ (Fallback `input keyevent`, `N=5`):** | `1,504.2 ms` | **`1,556.3 ms`** (~1.56s/ปุ่ม) | `1,636.7 ms` | `[1536.3, 1534.2, 1504.2, 1569.9, 1636.7]` |
| **หลังแก้ (`RemoteShellBridge` Persistent Pipe, `N=10`):** *(เชื่อมต่อครั้งแรก `2,968.6 ms`)* | `9.4 ms` | **`10.2 ms`** | `12.5 ms` | `[10.8, 9.7, 9.8, 10.4, 9.4, 10.5, 9.6, 9.8, 10.0, 12.5]` |
| **ผลต่างจริงบนทีวี:** | — | **เร็วขึ้น `152.6 เท่า`** | — | **ลด Latency ต่อปุ่มลง `99.3%` (`-1,546.1 ms`)** |

#### 2. หน่วยความจำบนเครื่อง TV จริง (ก่อนจัดการ vs หลังจัดการ Bloatware + รีบูต)

| ตัวชี้วัด (`dumpsys meminfo`, Total RAM `1,048,576 KB`) | ก่อนจัดการ Bloatware | หลังจัดการทันที (ก่อนรีบูต) | หลังรีบูตใช้งานจริง | ผลต่าง (ก่อน → หลังรีบูต) |
| :--- | :---: | :---: | :---: | :---: |
| **สถานะ RAM ของระบบ** | **`status critical`** | `status low` | **`status low`** | พ้นภาวะวิกฤตถาวร |
| **Free RAM (รวม Cached)** | `197,235 KB` (192.6 MB) | `248,116 KB` (242.3 MB) | **`300,858 KB` (293.8 MB)** | **`+103,623 KB` (+101.2 MB / +52.5%)** |
| **Kernel Free Physical** | `64,044 KB` (62.5 MB) | `35,480 KB` (34.6 MB) | **`182,652 KB` (178.4 MB)** | **`+118,608 KB` (+115.8 MB / +185.2%)** |
| **RAM ของ `KansoTV`** | `10,984 KB` (10.7 MB) | `12,819 KB` (12.5 MB) | **`11,717 KB` (11.4 MB)** | ~1.1% ของ RAM ทั้งเครื่อง |

---

### B. วัดเทียบ Launcher มาตรฐานบน Android Emulator (`arm64-v8a`, API 37, 4 GB RAM)

#### 1. เปรียบเทียบ Launcher เดิม vs KansoTV (`app-release.apk`)

| ตัวชี้วัด (`dumpsys meminfo`) | Launcher เดิม (`NexusLauncher`) | `KansoTV` (หน้า Home) | ผลต่างที่วัดได้ |
| :--- | :---: | :---: | :---: |
| **Total PSS RAM** | `72,489 KB` (**70.8 MB**) | `16,258 KB` (**15.9 MB**) | **ลดลง 77.6%** (ประหยัด **54.9 MB**) |
| **Java Heap** | `10,148 KB` (**9.9 MB**) | `1,248 KB` (**1.2 MB**) | **ลดลง 87.7%** (ใช้เพียง ~1/8) |
| **Native Heap** | `34,692 KB` (**33.9 MB**) | `9,024 KB` (**8.8 MB**) | **ลดลง 74.0%** |
| **จำนวน Views ในหน้าจอ** | `479 Views` | `63 Views` | **ลดลง 86.8%** (น้อยกว่า **7.6 เท่า**) |
| **Background Services ที่ทำงานค้าง** | `2 Services` | `0 Services` | **ลดลง 100%** |
| **Cold Launch Time (`N=5`)** | — | **Avg `695.8 ms`** (`493–881 ms`) | `[613, 881, 493, 742, 750]` ms |

#### 2. การคืน RAM แบบ On-Demand (`AppsDrawerController`) & ข้อมูล `KansoRemote`
- **App Drawer KansoTV (Emulator):** หน้า Home `15.9 MB` → เปิด App Drawer `128.4 MB` → ปิด App Drawer (`releaseMemory()`) เหลือ **`22.2 MB`** (**คืน RAM ทันที `108,662 KB` ~106.1 MB / 82.7%**)
- **`KansoRemote` (Emulator):** Cold Launch (`N=5`) เฉลี่ย **`323.8 ms`** (`284–385 ms`), RAM **`17,813 KB`** (`17.4 MB`), **`0` Background Services**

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
