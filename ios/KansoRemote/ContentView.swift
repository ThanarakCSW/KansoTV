import SwiftUI
import UIKit

struct ContentView: View {
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var adb = AdbTcpClient()
    @StateObject private var voice = VoiceRecognizer()

    @AppStorage("tv_host_port") private var savedHostPort = "192.168.0.104:5555"
    @AppStorage("use_trackpad_mode") private var isTrackpadMode = true

    @State private var voiceSummary = "แตะพูด เช่น \"ดูทีวี\" • \"เปิดยูทูบ\" • \"ค้นหา...\""
    @State private var commandText = ""
    @State private var showIpSheet = false
    @State private var showVoiceOverlay = false
    @State private var showSearchSheet = false
    @State private var ipDraft = ""

    @State private var swipeAccum: CGSize = .zero
    @State private var fingerLocation: CGPoint? = nil

    private let haptics = UIImpactFeedbackGenerator(style: .light)
    private let crimson = Color(red: 0.937, green: 0.267, blue: 0.267)
    private let crimsonDeep = Color(red: 0.498, green: 0.114, blue: 0.114)
    private let crimsonLight = Color(red: 0.988, green: 0.647, blue: 0.647)

    var body: some View {
        ZStack {
            // Black • White • Red Obsidian Backdrop
            LinearGradient(
                colors: [
                    Color(red: 0.020, green: 0.020, blue: 0.027),
                    Color(red: 0.039, green: 0.043, blue: 0.055),
                    Color(red: 0.016, green: 0.016, blue: 0.024)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .overlay(
                RadialGradient(
                    colors: [crimson.opacity(0.16), .clear],
                    center: .topLeading,
                    startRadius: 10,
                    endRadius: 340
                )
            )
            .ignoresSafeArea()

            GeometryReader { geo in
                let compact = geo.size.height < 690
                let narrow = geo.size.width <= 375
                let spacing: CGFloat = compact ? 8 : 10
                let padH: CGFloat = narrow ? 14 : 16
                let contentWidth = max(240, geo.size.width - padH * 2)

                if geo.size.height >= 580 {
                    remoteStack(
                        contentWidth: contentWidth,
                        compact: compact,
                        narrow: narrow,
                        spacing: spacing,
                        embeddedInScroll: false
                    )
                    .padding(.horizontal, padH)
                    .padding(.vertical, compact ? 6 : 10)
                    .frame(width: geo.size.width, height: geo.size.height, alignment: .top)
                } else {
                    ScrollView(showsIndicators: false) {
                        remoteStack(
                            contentWidth: contentWidth,
                            compact: true,
                            narrow: narrow,
                            spacing: 8,
                            embeddedInScroll: true
                        )
                        .padding(.horizontal, padH)
                        .padding(.vertical, 8)
                        .frame(width: geo.size.width)
                    }
                }
            }

            if showVoiceOverlay {
                voiceOrbOverlay
                    .transition(.opacity.combined(with: .scale(scale: 0.94)))
                    .zIndex(10)
            }
        }
        .preferredColorScheme(.dark)
        .onAppear {
            haptics.prepare()
            autoConnect(forceScan: false)
        }
        .onChange(of: scenePhase) { newPhase in
            switch newPhase {
            case .active:
                autoConnect(forceScan: false)
            case .background:
                closeVoiceOverlay()
                adb.disconnect()
            default:
                break
            }
        }
        .sheet(isPresented: $showSearchSheet) {
            searchSheetView
        }
        .alert("ตั้งค่า IP ทีวี (ADB)", isPresented: $showIpSheet) {
            TextField("192.168.0.104:5555", text: $ipDraft)
                .keyboardType(.URL)
            Button("เชื่อมต่อ") {
                if let parsed = VoiceCommandParser.parseHostPort(ipDraft) {
                    savedHostPort = "\(parsed.host):\(parsed.port)"
                    autoConnect(forceScan: false)
                }
            }
            Button("ค้นหาอัตโนมัติ") {
                autoConnect(forceScan: true)
            }
            Button("ยกเลิก", role: .cancel) {}
        }
    }

    // MARK: - Main Responsive Stack

    private func remoteStack(
        contentWidth: CGFloat,
        compact: Bool,
        narrow: Bool,
        spacing: CGFloat,
        embeddedInScroll: Bool
    ) -> some View {
        VStack(spacing: spacing) {
            topBar(narrow: narrow)
            voiceHeroButton(compact: compact)
            tvAndYouTubeRow(compact: compact)
            secondaryDock(compact: compact)

            directionPadSection(compact: compact)
                .frame(minHeight: isTrackpadMode ? 168 : 192)
                .frame(height: embeddedInScroll ? (isTrackpadMode ? 196 : 204) : nil)
                .frame(maxWidth: .infinity, maxHeight: embeddedInScroll ? nil : .infinity)

            bottomThumbBar(contentWidth: contentWidth, compact: compact)
            bottomUtilityRow(contentWidth: contentWidth, compact: compact)
        }
    }

    // MARK: - 1. Top Header with Mascot Logo

    private func topBar(narrow: Bool) -> some View {
        HStack(spacing: 8) {
            Image("BrandLogo")
                .resizable()
                .scaledToFit()
                .frame(width: 28, height: 28)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                .shadow(color: crimson.opacity(0.35), radius: 6, y: 2)

            Text("KansoRemote")
                .font(.system(size: narrow ? 16 : 17.5, weight: .semibold))
                .foregroundColor(.white)
                .lineLimit(1)
                .minimumScaleFactor(0.8)

            Spacer(minLength: 4)

            Button {
                tap()
                if adb.state == .disconnected || adb.state == .tvBusy {
                    autoConnect(forceScan: false)
                }
            } label: {
                HStack(spacing: 6) {
                    ZStack {
                        Circle()
                            .fill(statusColor.opacity(0.28))
                            .frame(width: 14, height: 14)
                        Circle()
                            .fill(statusColor)
                            .frame(width: 7, height: 7)
                    }
                    Text(statusText)
                        .font(.system(size: 11.5, weight: .medium))
                        .foregroundColor(.white)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                }
                .padding(.horizontal, 11)
                .frame(height: 34)
                .background(hardwareFill)
                .overlay(Capsule().stroke(Color.white.opacity(0.14), lineWidth: 1))
                .clipShape(Capsule())
            }
            .buttonStyle(TactileButtonStyle(pressedScale: 0.95))

            Button {
                tap()
                ipDraft = savedHostPort
                showIpSheet = true
            } label: {
                Image(systemName: "slider.horizontal.3")
                    .font(.system(size: 13.5, weight: .medium))
                    .foregroundColor(Color(white: 0.78))
                    .frame(width: 34, height: 34)
                    .background(hardwareFill)
                    .overlay(Circle().stroke(Color.white.opacity(0.14), lineWidth: 1))
                    .clipShape(Circle())
            }
            .buttonStyle(TactileButtonStyle(pressedScale: 0.93))
        }
        .frame(height: 36)
    }

    // MARK: - 2. Priority 1: Crimson-White Voice Hero

    private func voiceHeroButton(compact: Bool) -> some View {
        Button {
            tap()
            openVoiceSession()
        } label: {
            HStack(spacing: 14) {
                IdleMiniVoiceOrb(
                    size: compact ? 50 : 54,
                    crimson: crimson,
                    crimsonLight: crimsonLight,
                    crimsonDeep: crimsonDeep
                )

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 8) {
                        Text("สั่งการด้วยเสียง")
                            .font(.system(size: compact ? 15 : 16, weight: .semibold))
                            .foregroundColor(.white)
                            .lineLimit(1)

                        IdleEqualizerBars(crimson: crimson)
                    }

                    Text(voiceSummary)
                        .font(.system(size: compact ? 11.5 : 12))
                        .foregroundColor(Color(white: 0.68))
                        .lineLimit(1)
                        .truncationMode(.tail)
                }

                Spacer(minLength: 0)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, compact ? 10 : 12)
            .frame(maxWidth: .infinity)
            .background(
                LinearGradient(
                    colors: [
                        Color(red: 0.19, green: 0.055, blue: 0.070),
                        Color(red: 0.075, green: 0.067, blue: 0.086),
                        Color(red: 0.043, green: 0.043, blue: 0.055)
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            )
            .overlay(
                RoundedRectangle(cornerRadius: 22)
                    .stroke(
                        LinearGradient(
                            colors: [crimson.opacity(0.65), crimson.opacity(0.25)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 1
                    )
            )
            .clipShape(RoundedRectangle(cornerRadius: 22))
        }
        .buttonStyle(TactileButtonStyle(pressedScale: 0.98))
    }

    // MARK: - 3. Priority 2: TV & YouTube + System Dock

    private func tvAndYouTubeRow(compact: Bool) -> some View {
        HStack(spacing: 10) {
            shortcutTile(
                title: "TV",
                subtitle: "ช่องสัญญาณ",
                badgeText: "LIVE",
                showLiveDot: true,
                iconName: "tv",
                isCrimson: false,
                compact: compact
            ) {
                adb.sendShell(VoiceCommandParser.cmdTV)
            }

            ZStack(alignment: .topTrailing) {
                shortcutTile(
                    title: "YouTube",
                    subtitle: "เปิดทันที",
                    badgeText: "↻ รีสตาร์ท",
                    showLiveDot: false,
                    hideBadge: true,
                    iconName: "play.rectangle.fill",
                    isCrimson: true,
                    compact: compact
                ) {
                    adb.sendShell(VoiceCommandParser.cmdYouTube)
                }

                Button {
                    tap()
                    voiceSummary = "กำลังล้างแอปค้างและรีสตาร์ท YouTube..."
                    adb.sendShell(VoiceCommandParser.cmdRestartYouTube)
                } label: {
                    Text("↻ รีสตาร์ท")
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundColor(crimsonLight)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 5)
                        .background(crimson.opacity(0.20))
                        .overlay(
                            Capsule().stroke(crimson.opacity(0.42), lineWidth: 1)
                        )
                        .clipShape(Capsule())
                }
                .buttonStyle(TactileButtonStyle(pressedScale: 0.90))
                .padding(.top, compact ? 11 : 13)
                .padding(.trailing, 13)
            }
        }
    }

    private func shortcutTile(
        title: String,
        subtitle: String,
        badgeText: String,
        showLiveDot: Bool,
        hideBadge: Bool = false,
        iconName: String,
        isCrimson: Bool,
        compact: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            tap()
            action()
        } label: {
            VStack(alignment: .leading, spacing: compact ? 8 : 11) {
                HStack(alignment: .center) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 11)
                            .fill(isCrimson ? crimson.opacity(0.18) : Color.white.opacity(0.08))
                            .overlay(
                                RoundedRectangle(cornerRadius: 11)
                                    .stroke(isCrimson ? crimson.opacity(0.38) : Color.white.opacity(0.16), lineWidth: 1)
                            )
                            .frame(width: 34, height: 34)

                        Image(systemName: iconName)
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundColor(.white)
                    }

                    Spacer()

                    HStack(spacing: 4) {
                        if showLiveDot {
                            Circle()
                                .fill(crimson)
                                .frame(width: 6, height: 6)
                        }
                        Text(badgeText)
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundColor(isCrimson ? crimsonLight : Color(white: 0.90))
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3.5)
                    .background(isCrimson ? crimson.opacity(0.18) : Color.white.opacity(0.09))
                    .overlay(
                        Capsule().stroke(isCrimson ? crimson.opacity(0.36) : Color.white.opacity(0.18), lineWidth: 1)
                    )
                    .clipShape(Capsule())
                    .opacity(hideBadge ? 0 : 1)
                }

                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text(title)
                        .font(.system(size: compact ? 15 : 16, weight: .semibold))
                        .foregroundColor(.white)
                        .lineLimit(1)
                    Spacer(minLength: 2)
                    Text(subtitle)
                        .font(.system(size: 11))
                        .foregroundColor(isCrimson ? crimsonLight : Color(white: 0.64))
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                }
            }
            .padding(.horizontal, 13)
            .padding(.vertical, compact ? 10 : 12)
            .frame(maxWidth: .infinity)
            .background(
                LinearGradient(
                    colors: isCrimson
                        ? [crimson.opacity(0.24), Color(red: 0.16, green: 0.04, blue: 0.045), Color(red: 0.045, green: 0.045, blue: 0.055)]
                        : [Color.white.opacity(0.11), Color(red: 0.075, green: 0.078, blue: 0.094), Color(red: 0.045, green: 0.045, blue: 0.055)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            )
            .overlay(
                RoundedRectangle(cornerRadius: 20)
                    .stroke(isCrimson ? crimson.opacity(0.42) : Color.white.opacity(0.18), lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 20))
        }
        .buttonStyle(TactileButtonStyle(pressedScale: 0.96))
    }

    private func secondaryDock(compact: Bool) -> some View {
        HStack(spacing: 6) {
            dockItem("หน้าหลัก", systemIcon: "house", iconColor: crimsonLight, textColor: .white, compact: compact) {
                adb.sendShell(VoiceCommandParser.cmdHome)
            }
            dockItem("ตั้งค่า", systemIcon: "slider.horizontal.3", iconColor: Color(white: 0.72), textColor: Color(white: 0.85), compact: compact) {
                adb.sendShell(VoiceCommandParser.cmdSettings)
            }
            dockItem("Browser", systemIcon: "globe", iconColor: .white, textColor: .white, compact: compact) {
                adb.sendShell(VoiceCommandParser.cmdBrowser)
            }
            dockItem("ล้าง RAM", systemIcon: "bolt.fill", iconColor: crimsonLight, textColor: crimsonLight, compact: compact) {
                voiceSummary = "ล้าง RAM และปิดแอปค้างบนทีวีแล้ว"
                adb.sendShell(VoiceCommandParser.cmdClearRam)
            }
        }
    }

    private func dockItem(
        _ title: String,
        systemIcon: String,
        iconColor: Color,
        textColor: Color = .white,
        compact: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            tap()
            action()
        } label: {
            HStack(spacing: 4) {
                Image(systemName: systemIcon)
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundColor(iconColor)
                Text(title)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundColor(textColor)
                    .lineLimit(1)
                    .minimumScaleFactor(0.80)
            }
            .frame(maxWidth: .infinity)
            .frame(height: compact ? 38 : 40)
            .padding(.horizontal, 4)
            .background(hardwareFill)
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(Color.white.opacity(0.12), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(TactileButtonStyle(pressedScale: 0.95))
    }

    // MARK: - 4. Priority 3: Dot-Matrix Trackpad & Anodized D-Pad

    private func directionPadSection(compact: Bool) -> some View {
        ZStack(alignment: .topTrailing) {
            Group {
                if isTrackpadMode {
                    trackpadView
                        .transition(.opacity.combined(with: .scale(scale: 0.96)))
                } else {
                    circularDpadView(compact: compact)
                        .transition(.opacity.combined(with: .scale(scale: 0.96)))
                }
            }

            Button {
                tap()
                withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                    isTrackpadMode.toggle()
                }
            } label: {
                Text(isTrackpadMode ? "โหมดปุ่ม" : "โหมดปัด")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundColor(Color(white: 0.78))
                    .padding(.horizontal, 11)
                    .padding(.vertical, 5)
                    .background(hardwareFill)
                    .overlay(Capsule().stroke(Color.white.opacity(0.15), lineWidth: 1))
                    .clipShape(Capsule())
            }
            .buttonStyle(TactileButtonStyle(pressedScale: 0.94))
            .padding(10)
        }
        .background(Color(red: 0.032, green: 0.035, blue: 0.047))
        .overlay(RoundedRectangle(cornerRadius: 24).stroke(Color.white.opacity(0.13), lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 24))
    }

    private var trackpadView: some View {
        ZStack {
            // Dedicated gesture surface UNDER edge buttons so edge taps & vertical swipes never conflict
            Canvas { ctx, size in
                let center = fingerLocation ?? CGPoint(x: size.width * 0.5, y: size.height * 0.5)
                let radius = min(size.width, size.height) * (fingerLocation != nil ? 0.58 : 0.42)
                let alpha = fingerLocation != nil ? 0.30 : 0.11
                let glow = Gradient(colors: [crimson.opacity(alpha), .white.opacity(alpha * 0.32), .clear])
                ctx.fill(
                    Path(CGRect(origin: .zero, size: size)),
                    with: .radialGradient(glow, center: center, startRadius: 0, endRadius: radius)
                )

                let spacing: CGFloat = 16
                var y = spacing * 0.75
                while y < size.height - spacing * 0.5 {
                    var x = spacing * 0.75
                    while x < size.width - spacing * 0.5 {
                        ctx.fill(
                            Path(ellipseIn: CGRect(x: x - 1, y: y - 1, width: 2, height: 2)),
                            with: .color(Color.white.opacity(0.095))
                        )
                        x += spacing
                    }
                    y += spacing
                }

                let rOuter = min(size.width, size.height) * 0.36
                let rInner = min(size.width, size.height) * 0.22
                ctx.stroke(
                    Path(ellipseIn: CGRect(x: size.width * 0.5 - rOuter, y: size.height * 0.5 - rOuter, width: rOuter * 2, height: rOuter * 2)),
                    with: .color(Color.white.opacity(0.055)),
                    lineWidth: 1
                )
                ctx.stroke(
                    Path(ellipseIn: CGRect(x: size.width * 0.5 - rInner, y: size.height * 0.5 - rInner, width: rInner * 2, height: rInner * 2)),
                    with: .color(crimson.opacity(0.11)),
                    lineWidth: 1
                )
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        fingerLocation = value.location
                        let dx = value.translation.width - swipeAccum.width
                        let dy = value.translation.height - swipeAccum.height
                        let threshold: CGFloat = 34
                        if abs(dx) >= threshold || abs(dy) >= threshold {
                            tap()
                            if abs(dx) > abs(dy) {
                                adb.sendKey(dx > 0 ? VoiceCommandParser.KeyCode.dpadRight : VoiceCommandParser.KeyCode.dpadLeft)
                            } else {
                                adb.sendKey(dy > 0 ? VoiceCommandParser.KeyCode.dpadDown : VoiceCommandParser.KeyCode.dpadUp)
                            }
                            swipeAccum = value.translation
                        }
                    }
                    .onEnded { value in
                        fingerLocation = nil
                        if hypot(value.translation.width, value.translation.height) < 14 {
                            tap()
                            adb.sendKey(VoiceCommandParser.KeyCode.dpadCenter)
                        }
                        swipeAccum = .zero
                    }
            )

            // Edge Arrows
            VStack {
                edgeArrow("chevron.up") { adb.sendKey(VoiceCommandParser.KeyCode.dpadUp) }
                Spacer()
                edgeArrow("chevron.down") { adb.sendKey(VoiceCommandParser.KeyCode.dpadDown) }
            }
            .padding(.vertical, 6)

            HStack {
                edgeArrow("chevron.left") { adb.sendKey(VoiceCommandParser.KeyCode.dpadLeft) }
                Spacer()
                edgeArrow("chevron.right") { adb.sendKey(VoiceCommandParser.KeyCode.dpadRight) }
            }
            .padding(.horizontal, 6)

            // Center Hint
            VStack(spacing: 8) {
                Text("OK")
                    .font(.system(size: 13.5, weight: .semibold))
                    .foregroundColor(.white)
                    .frame(width: 54, height: 54)
                    .background(hardwareFill)
                    .overlay(Circle().stroke(crimson.opacity(0.45), lineWidth: 1))
                    .clipShape(Circle())
                    .shadow(color: crimson.opacity(0.18), radius: 10)

                Text("ปัดนิ้วเพื่อเลื่อน • แตะเพื่อตกลง")
                    .font(.system(size: 12))
                    .foregroundColor(Color(white: 0.65))
                    .lineLimit(1)
            }
            .allowsHitTesting(false)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func edgeArrow(_ icon: String, action: @escaping () -> Void) -> some View {
        Button {
            tap()
            action()
        } label: {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundColor(Color.white.opacity(0.62))
                .frame(width: 42, height: 36)
                .contentShape(Rectangle())
        }
        .buttonStyle(TactileButtonStyle(pressedScale: 0.88))
    }

    private func circularDpadView(compact: Bool) -> some View {
        let ringSize: CGFloat = compact ? 168 : 184
        let okSize: CGFloat = compact ? 66 : 72

        return ZStack {
            Circle()
                .fill(
                    RadialGradient(
                        colors: [Color.white.opacity(0.085), Color(white: 0.05)],
                        center: UnitPoint(x: 0.5, y: 0.2),
                        startRadius: 10,
                        endRadius: ringSize * 0.6
                    )
                )
                .overlay(Circle().stroke(Color.white.opacity(0.15), lineWidth: 1))
                .frame(width: ringSize, height: ringSize)

            VStack {
                dpadDirBtn("chevron.up") { adb.sendKey(VoiceCommandParser.KeyCode.dpadUp) }
                Spacer()
                dpadDirBtn("chevron.down") { adb.sendKey(VoiceCommandParser.KeyCode.dpadDown) }
            }
            .frame(height: ringSize - 8)

            HStack {
                dpadDirBtn("chevron.left") { adb.sendKey(VoiceCommandParser.KeyCode.dpadLeft) }
                Spacer()
                dpadDirBtn("chevron.right") { adb.sendKey(VoiceCommandParser.KeyCode.dpadRight) }
            }
            .frame(width: ringSize - 8)

            Button {
                tap()
                adb.sendKey(VoiceCommandParser.KeyCode.dpadCenter)
            } label: {
                Text("OK")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(.white)
                    .frame(width: okSize, height: okSize)
                    .background(
                        LinearGradient(
                            colors: [crimson.opacity(0.90), Color(red: 0.55, green: 0.08, blue: 0.08)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .overlay(Circle().stroke(crimsonLight.opacity(0.55), lineWidth: 1))
                    .clipShape(Circle())
                    .shadow(color: crimson.opacity(0.32), radius: 12)
            }
            .buttonStyle(TactileButtonStyle(pressedScale: 0.92))
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func dpadDirBtn(_ icon: String, action: @escaping () -> Void) -> some View {
        Button {
            tap()
            action()
        } label: {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(.white)
                .frame(width: 48, height: 42)
                .contentShape(Rectangle())
        }
        .buttonStyle(TactileButtonStyle(pressedScale: 0.88))
    }

    // MARK: - 5. Hardware Bottom Thumb Controls

    private func bottomThumbBar(contentWidth: CGFloat, compact: Bool) -> some View {
        let gap: CGFloat = 8
        let usable = max(200, contentWidth - gap * 2)
        let smallW = floor(usable * 0.27)
        let rockerW = max(110, usable - smallW * 2)
        let rowH: CGFloat = compact ? 48 : 52

        return HStack(spacing: gap) {
            iconThumbBtn("chevron.left", title: "กลับ", width: smallW, height: rowH) {
                adb.sendKey(VoiceCommandParser.KeyCode.back)
            }

            iconThumbBtn("playpause", title: "เล่น/หยุด", width: smallW, height: rowH) {
                adb.sendKey(VoiceCommandParser.KeyCode.mediaPlayPause)
            }

            HStack(spacing: 0) {
                Button {
                    tap()
                    adb.sendKey(VoiceCommandParser.KeyCode.volumeDown)
                } label: {
                    Text("−")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .contentShape(Rectangle())
                }
                .buttonStyle(TactileButtonStyle(pressedScale: 0.92))

                Divider().background(Color.white.opacity(0.12)).padding(.vertical, 10)

                Button {
                    tap()
                    adb.sendKey(VoiceCommandParser.KeyCode.volumeMute)
                } label: {
                    Image(systemName: "speaker.slash.fill")
                        .font(.system(size: 14))
                        .foregroundColor(crimsonLight)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .contentShape(Rectangle())
                }
                .buttonStyle(TactileButtonStyle(pressedScale: 0.92))

                Divider().background(Color.white.opacity(0.12)).padding(.vertical, 10)

                Button {
                    tap()
                    adb.sendKey(VoiceCommandParser.KeyCode.volumeUp)
                } label: {
                    Text("+")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .contentShape(Rectangle())
                }
                .buttonStyle(TactileButtonStyle(pressedScale: 0.92))
            }
            .frame(width: rockerW, height: rowH)
            .background(hardwareFill)
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(Color.white.opacity(0.12), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 16))
        }
    }

    private func iconThumbBtn(
        _ icon: String,
        title: String,
        width: CGFloat,
        height: CGFloat,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            tap()
            action()
        } label: {
            VStack(spacing: 2) {
                Image(systemName: icon)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(.white)
                Text(title)
                    .font(.system(size: 11))
                    .foregroundColor(Color(white: 0.65))
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
            }
            .frame(width: width, height: height)
            .background(hardwareFill)
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(Color.white.opacity(0.12), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(TactileButtonStyle(pressedScale: 0.95))
    }

    private func bottomUtilityRow(contentWidth: CGFloat, compact: Bool) -> some View {
        let gap: CGFloat = 8
        let usable = max(200, contentWidth - gap)
        let chW = floor(usable * 0.38)
        let searchW = max(120, usable - chW)
        let rowH: CGFloat = compact ? 40 : 42

        return HStack(spacing: gap) {
            HStack(spacing: 0) {
                Button {
                    tap()
                    adb.sendKey(VoiceCommandParser.KeyCode.channelDown)
                } label: {
                    Text("CH −")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(Color(white: 0.72))
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .contentShape(Rectangle())
                }
                .buttonStyle(TactileButtonStyle(pressedScale: 0.92))

                Divider().background(Color.white.opacity(0.12)).padding(.vertical, 8)

                Button {
                    tap()
                    adb.sendKey(VoiceCommandParser.KeyCode.channelUp)
                } label: {
                    Text("CH +")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(Color(white: 0.72))
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .contentShape(Rectangle())
                }
                .buttonStyle(TactileButtonStyle(pressedScale: 0.92))
            }
            .frame(width: chW, height: rowH)
            .background(hardwareFill)
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(Color.white.opacity(0.12), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 14))

            Button {
                tap()
                showSearchSheet = true
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(crimsonLight)
                    Text("พิมพ์ / ค้นหา YouTube")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(.white)
                        .lineLimit(1)
                        .minimumScaleFactor(0.82)
                }
                .frame(width: searchW, height: rowH)
                .background(hardwareFill)
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(Color.white.opacity(0.12), lineWidth: 1))
                .clipShape(RoundedRectangle(cornerRadius: 14))
            }
            .buttonStyle(TactileButtonStyle(pressedScale: 0.97))
        }
    }

    // MARK: - Center Voice Orb Overlay

    private var voiceOrbOverlay: some View {
        VStack(spacing: 14) {
            Text("KANSO VOICE")
                .font(.system(size: 12, weight: .semibold))
                .tracking(1.6)
                .foregroundColor(crimson)
                .padding(.top, 24)

            Text(voice.isListening ? "กำลังฟัง... พูดคำสั่งได้เลย" : "กำลังประมวลผล...")
                .font(.system(size: 14))
                .foregroundColor(Color(white: 0.76))

            Spacer()

            Button {
                tap()
                if voice.isListening {
                    voice.toggleListening(
                        onResult: { handleSpoken($0) },
                        onError: { _ in closeVoiceOverlay() }
                    )
                } else {
                    closeVoiceOverlay()
                }
            } label: {
                VoiceOrbLiveView(
                    audioLevel: voice.audioLevel,
                    crimson: crimson,
                    crimsonLight: crimsonLight,
                    crimsonDeep: crimsonDeep
                )
            }
            .buttonStyle(TactileButtonStyle(pressedScale: 0.95))

            Text(voice.liveTranscript.isEmpty ? "\"...\"" : "\"\(voice.liveTranscript)\"")
                .font(.system(size: 18, weight: .medium))
                .foregroundColor(.white)
                .multilineTextAlignment(.center)
                .lineLimit(3)
                .padding(.top, 14)

            Text("ลองพูด: \"ดูทีวี\", \"เปิดยูทูบ\", \"ค้นหา เพลงชิลล์\", \"เพิ่มเสียง\"")
                .font(.system(size: 12))
                .foregroundColor(Color(white: 0.56))
                .multilineTextAlignment(.center)

            Spacer()

            Button {
                tap()
                closeVoiceOverlay()
            } label: {
                Text("ปิด / ยกเลิก")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(.white)
                    .padding(.horizontal, 26)
                    .padding(.vertical, 11)
                    .background(hardwareFill)
                    .overlay(Capsule().stroke(Color.white.opacity(0.18), lineWidth: 1))
                    .clipShape(Capsule())
            }
            .buttonStyle(TactileButtonStyle(pressedScale: 0.95))
            .padding(.bottom, 16)
        }
        .padding(.horizontal, 24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(red: 0.024, green: 0.024, blue: 0.035).opacity(0.97).ignoresSafeArea())
    }

    // MARK: - Search / Text Bottom Sheet

    private var searchSheetView: some View {
        VStack(spacing: 14) {
            HStack {
                Text("พิมพ์ข้อความ / ค้นหา YouTube")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(.white)
                Spacer()
                Button("ปิด") { showSearchSheet = false }
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundColor(Color(white: 0.78))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(hardwareFill)
                    .overlay(Capsule().stroke(Color.white.opacity(0.15), lineWidth: 1))
                    .clipShape(Capsule())
            }

            TextField("พิมพ์ชื่อคลิปภาษาไทย หรือข้อความภาษาอังกฤษ...", text: $commandText)
                .font(.system(size: 13.5))
                .foregroundColor(.white)
                .submitLabel(.search)
                .onSubmit {
                    searchYouTube()
                    showSearchSheet = false
                }
                .padding(.horizontal, 14)
                .frame(height: 46)
                .background(Color.white.opacity(0.06))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(crimson.opacity(0.38), lineWidth: 1))
                .clipShape(RoundedRectangle(cornerRadius: 12))

            HStack(spacing: 10) {
                Button {
                    tap()
                    if let cmd = VoiceCommandParser.buildAsciiInputCommand(commandText) {
                        adb.sendShell(cmd)
                        showSearchSheet = false
                    } else {
                        voiceSummary = "พิมพ์อังกฤษเพื่อส่งตรง หรือกด 'ค้นหาใน YouTube'"
                    }
                } label: {
                    Text("ส่งข้อความ (อังกฤษ)")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(Color(white: 0.80))
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                        .background(hardwareFill)
                        .overlay(RoundedRectangle(cornerRadius: 14).stroke(Color.white.opacity(0.15), lineWidth: 1))
                        .clipShape(RoundedRectangle(cornerRadius: 14))
                }
                .buttonStyle(TactileButtonStyle(pressedScale: 0.96))

                Button {
                    tap()
                    searchYouTube()
                    showSearchSheet = false
                } label: {
                    Text("ค้นหาใน YouTube")
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                        .background(
                            LinearGradient(
                                colors: [crimson, crimsonDeep],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                        .overlay(RoundedRectangle(cornerRadius: 14).stroke(crimsonLight.opacity(0.55), lineWidth: 1))
                        .clipShape(RoundedRectangle(cornerRadius: 14))
                }
                .buttonStyle(TactileButtonStyle(pressedScale: 0.96))
            }

            Spacer(minLength: 0)
        }
        .padding(.horizontal, 18)
        .padding(.top, 20)
        .padding(.bottom, 14)
        .background(Color(red: 0.090, green: 0.094, blue: 0.118).ignoresSafeArea())
        .presentationDetents([.height(245), .medium])
        .presentationDragIndicator(.visible)
    }

    // MARK: - Helpers

    private var hardwareFill: LinearGradient {
        LinearGradient(
            colors: [Color(red: 0.137, green: 0.141, blue: 0.169), Color(red: 0.063, green: 0.067, blue: 0.082)],
            startPoint: .top,
            endPoint: .bottom
        )
    }

    private func openVoiceSession() {
        withAnimation(.easeOut(duration: 0.22)) {
            showVoiceOverlay = true
        }
        voice.toggleListening(
            onResult: { spoken in
                handleSpoken(spoken)
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                    closeVoiceOverlay()
                }
            },
            onError: { err in
                voiceSummary = err
                closeVoiceOverlay()
            }
        )
    }

    private func closeVoiceOverlay() {
        voice.stop()
        withAnimation(.easeInOut(duration: 0.18)) {
            showVoiceOverlay = false
        }
    }

    private func autoConnect(forceScan: Bool) {
        let parsed = VoiceCommandParser.parseHostPort(savedHostPort)
        let host = parsed?.host ?? "192.168.0.104"
        let port = parsed?.port ?? 5555
        adb.connectAuto(preferredHost: host, port: port, forceScan: forceScan) { discovered in
            savedHostPort = "\(discovered):\(port)"
        }
    }

    private func handleSpoken(_ spoken: String) {
        switch VoiceCommandParser.parse(spoken) {
        case .key(let code, let repeatCount, let label):
            voiceSummary = "\"\(spoken)\" → \(label)"
            adb.sendKey(code, repeatCount: repeatCount)
        case .shell(let cmd, let label):
            voiceSummary = "\"\(spoken)\" → \(label)"
            adb.sendShell(cmd)
        case .unmatched(let text):
            commandText = text
            voiceSummary = "\"\(text)\" — กด 'พิมพ์ / ค้นหา YouTube'"
            showSearchSheet = true
        }
    }

    private func searchYouTube() {
        let q = commandText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        if case .shell(let cmd, _) = VoiceCommandParser.buildYouTubeSearchCommand(q) {
            adb.sendShell(cmd)
        }
    }

    private func tap() {
        haptics.impactOccurred()
    }

    private var statusText: String {
        switch adb.state {
        case .connected: return "TV พร้อม"
        case .connecting: return "กำลังเชื่อม..."
        case .scanning: return "กำลังหาทีวี..."
        case .waitingTvAuth: return "กด Allow บนทีวี"
        case .tvBusy: return "เครื่องอื่นใช้อยู่"
        case .disconnected: return "แตะลองใหม่"
        }
    }

    private var statusColor: Color {
        switch adb.state {
        case .connected: return Color(red: 0.20, green: 0.83, blue: 0.60)
        case .connecting, .scanning, .waitingTvAuth, .tvBusy: return .yellow
        case .disconnected: return crimson
        }
    }
}

// MARK: - Shared Tactile & Animated Visual Components

private struct TactileButtonStyle: ButtonStyle {
    var pressedScale: CGFloat = 0.96

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? pressedScale : 1.0)
            .opacity(configuration.isPressed ? 0.90 : 1.0)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}

private struct IdleMiniVoiceOrb: View {
    let size: CGFloat
    let crimson: Color
    let crimsonLight: Color
    let crimsonDeep: Color

    @State private var breathe = false

    var body: some View {
        ZStack {
            Circle()
                .fill(crimson.opacity(breathe ? 0.34 : 0.18))
                .frame(width: size + 8, height: size + 8)
                .blur(radius: 6)

            Circle()
                .fill(
                    RadialGradient(
                        colors: [.white, crimsonLight, crimson, crimsonDeep],
                        center: UnitPoint(x: 0.30, y: 0.26),
                        startRadius: 2,
                        endRadius: size * 0.62
                    )
                )
                .overlay(Circle().stroke(crimsonLight.opacity(0.65), lineWidth: 1))
                .frame(width: size, height: size)
                .scaleEffect(breathe ? 1.05 : 0.96)

            Image(systemName: "mic.fill")
                .font(.system(size: size * 0.39, weight: .semibold))
                .foregroundColor(.white)
        }
        .onAppear {
            withAnimation(.easeInOut(duration: 1.7).repeatForever(autoreverses: true)) {
                breathe = true
            }
        }
    }
}

private struct IdleEqualizerBars: View {
    let crimson: Color
    @State private var animateBars = false

    private let specs: [(height: CGFloat, minScale: CGFloat, maxScale: CGFloat, duration: Double, isWhite: Bool)] = [
        (12, 0.45, 1.05, 0.62, false),
        (15, 0.55, 1.20, 0.51, true),
        (11, 0.40, 1.15, 0.68, false),
        (13, 0.58, 1.00, 0.55, true)
    ]

    var body: some View {
        HStack(spacing: 3) {
            ForEach(0..<specs.count, id: \.self) { idx in
                let spec = specs[idx]
                Capsule()
                    .fill(spec.isWhite ? Color.white : crimson)
                    .frame(width: 2.5, height: spec.height)
                    .scaleEffect(y: animateBars ? spec.maxScale : spec.minScale, anchor: .center)
                    .animation(
                        .easeInOut(duration: spec.duration)
                            .repeatForever(autoreverses: true)
                            .delay(Double(idx) * 0.08),
                        value: animateBars
                    )
            }
        }
        .onAppear {
            animateBars = true
        }
    }
}

private struct VoiceOrbLiveView: View {
    let audioLevel: CGFloat
    let crimson: Color
    let crimsonLight: Color
    let crimsonDeep: Color

    var body: some View {
        TimelineView(.animation) { timeline in
            let t = timeline.date.timeIntervalSinceReferenceDate
            let wave1 = CGFloat((t * 0.55).truncatingRemainder(dividingBy: 1.0))
            let wave2 = CGFloat((t * 0.55 + 0.5).truncatingRemainder(dividingBy: 1.0))
            let breathe = CGFloat(sin(t * 2.5)) * 0.03
            let coreScale = 1.0 + breathe + audioLevel * 0.18

            ZStack {
                Circle()
                    .stroke(crimson.opacity((1.0 - wave1) * 0.55), lineWidth: 1.6)
                    .frame(width: 146, height: 146)
                    .scaleEffect(0.95 + wave1 * 0.42)

                Circle()
                    .stroke(Color.white.opacity((1.0 - wave2) * 0.45), lineWidth: 1.4)
                    .frame(width: 146, height: 146)
                    .scaleEffect(0.95 + wave2 * 0.42)

                Circle()
                    .stroke(
                        AngularGradient(
                            colors: [.white.opacity(0.85), crimson, .clear, crimsonLight, .white.opacity(0.85)],
                            center: .center,
                            angle: .degrees(t * 60.0)
                        ),
                        lineWidth: 2.5
                    )
                    .frame(width: 152, height: 152)
                    .scaleEffect(1.0 + breathe * 0.5 + audioLevel * 0.08)

                Circle()
                    .fill(
                        RadialGradient(
                            colors: [
                                .white,
                                crimsonLight,
                                crimson,
                                crimsonDeep,
                                Color(red: 0.06, green: 0.02, blue: 0.03)
                            ],
                            center: UnitPoint(x: 0.32, y: 0.28),
                            startRadius: 4,
                            endRadius: 88
                        )
                    )
                    .frame(width: 136, height: 136)
                    .scaleEffect(coreScale)
                    .shadow(color: crimson.opacity(0.65), radius: 32)

                Image(systemName: "mic.fill")
                    .font(.system(size: 32, weight: .medium))
                    .foregroundColor(.white)
                    .scaleEffect(1.0 + audioLevel * 0.10)
            }
            .frame(width: 210, height: 210)
        }
    }
}
