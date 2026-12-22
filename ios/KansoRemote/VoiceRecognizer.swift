import AVFoundation
import Foundation
import Speech

/// Thai/English speech recognizer using Apple's Speech.framework with automatic silence stop.
final class VoiceRecognizer: ObservableObject {

    @Published private(set) var isListening = false
    @Published private(set) var liveTranscript = ""
    @Published private(set) var audioLevel: CGFloat = 0

    private let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "th-TH"))
    private let audioEngine = AVAudioEngine()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var silenceTimer: Timer?
    private var onFinalResult: ((String) -> Void)?

    func toggleListening(onResult: @escaping (String) -> Void, onError: @escaping (String) -> Void) {
        if isListening {
            stopAndCommit()
            return
        }
        onFinalResult = onResult

        SFSpeechRecognizer.requestAuthorization { [weak self] authStatus in
            DispatchQueue.main.async {
                guard let self else { return }
                guard authStatus == .authorized else {
                    onError("กรุณาอนุญาตสิทธิ์ Speech Recognition ในการตั้งค่า")
                    return
                }
                AVAudioSession.sharedInstance().requestRecordPermission { granted in
                    DispatchQueue.main.async {
                        if granted {
                            self.beginSession(onError: onError)
                        } else {
                            onError("กรุณาอนุญาตสิทธิ์ไมโครโฟนเพื่อใช้คำสั่งเสียง")
                        }
                    }
                }
            }
        }
    }

    func stop() {
        silenceTimer?.invalidate()
        silenceTimer = nil
        if audioEngine.isRunning {
            audioEngine.stop()
            audioEngine.inputNode.removeTap(onBus: 0)
        }
        request?.endAudio()
        request = nil
        task?.cancel()
        task = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        isListening = false
    }

    private func stopAndCommit() {
        let text = liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines)
        let cb = onFinalResult
        stop()
        if !text.isEmpty {
            cb?(text)
        }
    }

    private func beginSession(onError: @escaping (String) -> Void) {
        stop()
        guard let recognizer, recognizer.isAvailable else {
            onError("บริการแปลงเสียงยังไม่พร้อมใช้งาน")
            return
        }

        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.record, mode: .measurement, options: .duckOthers)
            try session.setActive(true, options: .notifyOthersOnDeactivation)

            let req = SFSpeechAudioBufferRecognitionRequest()
            req.shouldReportPartialResults = true
            self.request = req

            let inputNode = audioEngine.inputNode
            let format = inputNode.outputFormat(forBus: 0)
            inputNode.removeTap(onBus: 0)
            inputNode.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self, weak req] buffer, _ in
                req?.append(buffer)
                guard let channelData = buffer.floatChannelData?[0] else { return }
                let count = Int(buffer.frameLength)
                guard count > 0 else { return }
                var sum: Float = 0
                for i in 0..<count {
                    let s = channelData[i]
                    sum += s * s
                }
                let rms = sqrt(sum / Float(count))
                let normalized = CGFloat(min(1.0, max(0.0, rms * 10.0)))
                DispatchQueue.main.async {
                    self?.audioLevel = normalized
                }
            }

            audioEngine.prepare()
            try audioEngine.start()

            liveTranscript = ""
            isListening = true

            task = recognizer.recognitionTask(with: req) { [weak self] result, error in
                guard let self else { return }
                if let result {
                    let text = result.bestTranscription.formattedString
                    self.liveTranscript = text
                    if result.isFinal {
                        self.stopAndCommit()
                    } else {
                        self.resetSilenceTimer()
                    }
                }
                if error != nil && self.isListening {
                    self.stopAndCommit()
                }
            }
        } catch {
            stop()
            onError("เปิดไมโครโฟนไม่สำเร็จ")
        }
    }

    private func resetSilenceTimer() {
        silenceTimer?.invalidate()
        silenceTimer = Timer.scheduledTimer(withTimeInterval: 1.25, repeats: false) { [weak self] _ in
            self?.stopAndCommit()
        }
    }
}
