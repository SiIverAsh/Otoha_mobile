import AVFoundation
import Combine
import Foundation
import MediaPlayer
import OSLog

/// Owns the current stream and system controls. Compose owns the queue.
@MainActor
final class AudioPlayer: NSObject {
    /// Position, duration, playback intent and actual playback.
    /// A duration of zero means the stream length is still unknown.
    var onProgress: ((Int64, Int64, Bool, Bool) -> Void)?
    var onError: ((String) -> Void)?
    var onEnded: (() -> Void)?
    var onNext: (() -> Void)?
    var onPrevious: (() -> Void)?

    private let player = AVPlayer()
    private let session = AVAudioSession.sharedInstance()
    private let nowPlaying = MPNowPlayingInfoCenter.default()
    private var subscriptions = Set<AnyCancellable>()
    private var wantsPlayback = false
    private var interruptedOutput: String?
    private var pendingSeek: (id: UUID, target: CMTime)?
    private static let milliseconds: CMTimeScale = 1_000

    private var clipStart = CMTime.zero

    func play(
        url: String, title: String, artist: String, positionMs: Int64,
        startMs: Int64, durationMs: Int64, speed: Float
    ) {
        clearItem()
        guard let stream = URL(string: url), stream.scheme?.lowercased() == "https",
            let host = stream.host, !host.isEmpty, stream.user == nil, stream.password == nil
        else {
            fail("播放地址无效，请重新打开作品。")
            return
        }

        let item = AVPlayerItem(url: stream)
        clipStart = CMTime(value: startMs, timescale: Self.milliseconds)
        if durationMs > 0 {
            item.forwardPlaybackEndTime = clipStart + CMTime(value: durationMs, timescale: Self.milliseconds)
        }
        player.defaultRate = speed
        player.replaceCurrentItem(with: item)
        nowPlaying.nowPlayingInfo = [
            MPMediaItemPropertyTitle: title,
            MPMediaItemPropertyArtist: artist,
        ]
        observe(item)
        registerCommands()
        if positionMs > 0 || startMs > 0 { seek(positionMs: positionMs) }
        resume()
    }

    func pause() {
        wantsPlayback = false
        player.pause()
        publish()
    }

    func resume() {
        guard let item = player.currentItem else { return }
        do {
            try session.setCategory(.playback, mode: .spokenAudio)
            try session.setActive(true)
        } catch {
            fail("无法启用音频播放，请检查当前音频设备后重试。")
            return
        }
        interruptedOutput = nil
        wantsPlayback = true
        let end = endTime(item)
        if pendingSeek == nil, end.isNumeric, item.currentTime() >= end {
            seek(positionMs: 0)
        }
        player.play()
        publish()
    }

    func seek(positionMs: Int64) {
        guard let item = player.currentItem else { return }
        let requested = clipStart + CMTime(value: max(0, positionMs), timescale: Self.milliseconds)
        let end = endTime(item)
        let target = end.isNumeric ? min(requested, end) : requested
        // Repeated scrubs can request the same time before completion.
        let seekID = UUID()
        pendingSeek = (seekID, target)
        player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero) {
            [weak self, weak item] _ in
            DispatchQueue.main.async { [weak self, weak item] in
                guard let self, let item, self.player.currentItem === item,
                    self.pendingSeek?.id == seekID
                else { return }
                // Even an interrupted seek must return to the clock.
                self.pendingSeek = nil
                self.publish()
            }
        }
        publish()
    }

    func setSpeed(_ speed: Float) {
        player.defaultRate = speed
        if player.timeControlStatus != .paused { player.rate = speed }
        publish()
    }

    func stop() {
        clearItem()
        do {
            try session.setActive(false, options: .notifyOthersOnDeactivation)
        } catch {
            Logger().warning("Audio session deactivation failed: \((error as NSError).code)")
        }
    }

    private func clearItem() {
        subscriptions.removeAll()
        player.pause()
        player.replaceCurrentItem(with: nil)
        nowPlaying.nowPlayingInfo = nil
        pendingSeek = nil
        wantsPlayback = false
        interruptedOutput = nil
    }

    private func fail(_ message: String) {
        stop()
        onError?(message)
    }

    private func observe(_ item: AVPlayerItem) {
        let interval = CMTime(value: 1, timescale: 2)
        let token = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) {
            [weak self] _ in
            MainActor.assumeIsolated { self?.reportProgress() }
        }
        AnyCancellable { [player] in player.removeTimeObserver(token) }.store(in: &subscriptions)

        listen(item.publisher(for: \.status), for: item) { audio, status in
            if status == .failed {
                audio.fail("无法载入这条音轨，请刷新作品后重试。")
            } else if status == .readyToPlay {
                audio.publish()
            }
        }
        listen(player.publisher(for: \.timeControlStatus), for: item) { audio, _ in audio.publish()
        }

        let center = NotificationCenter.default
        let ended = center.publisher(for: AVPlayerItem.didPlayToEndTimeNotification, object: item)
        listen(ended, for: item) { audio, _ in
            audio.pause()
            if audio.player.currentItem === item { audio.onEnded?() }
        }
        let failed = center.publisher(
            for: AVPlayerItem.failedToPlayToEndTimeNotification, object: item)
        listen(failed, for: item) { audio, _ in audio.fail("播放中断，请检查网络后重试。") }
        let interruptions = center.publisher(
            for: AVAudioSession.interruptionNotification, object: session)
        listen(interruptions, for: item) { audio, note in audio.handleInterruption(note) }
        let routes = center.publisher(for: AVAudioSession.routeChangeNotification, object: session)
        listen(routes, for: item) { audio, note in
            let reason = note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt
            if reason == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue {
                audio.pause()
            }
        }
    }

    // A track can change while an event waits on the main queue.
    private func listen<Events: Publisher>(
        _ events: Events, for item: AVPlayerItem,
        handle: @escaping (AudioPlayer, Events.Output) -> Void
    ) where Events.Failure == Never {
        events.receive(on: DispatchQueue.main)
            .sink { [weak self, weak item] event in
                guard let self, let item, self.player.currentItem === item else { return }
                handle(self, event)
            }
            .store(in: &subscriptions)
    }

    private func handleInterruption(_ note: Notification) {
        guard let type = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt else { return }
        if type == AVAudioSession.InterruptionType.began.rawValue {
            interruptedOutput = session.currentRoute.outputs.first?.uid
            player.pause()
            publish()
        } else if let previousOutput = interruptedOutput {
            interruptedOutput = nil
            let flags = note.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
            // Don't resume through the speaker after a headset disconnect.
            if wantsPlayback, session.currentRoute.outputs.first?.uid == previousOutput,
                AVAudioSession.InterruptionOptions(rawValue: flags).contains(.shouldResume)
            {
                resume()
            } else {
                pause()
            }
        }
    }

    // Compose and lock-screen controls use the chapter's own timeline.
    private func endTime(_ item: AVPlayerItem) -> CMTime {
        item.forwardPlaybackEndTime.isNumeric ? item.forwardPlaybackEndTime : item.duration
    }

    private func reportProgress() {
        // An unresolved stream must not displace the last good bookmark.
        guard let item = player.currentItem, item.status == .readyToPlay else { return }
        let current = pendingSeek?.target ?? item.currentTime()
        let position = (current - clipStart).convertScale(Self.milliseconds, method: .roundTowardZero)
        let duration = (endTime(item) - clipStart).convertScale(Self.milliseconds, method: .roundTowardZero)
        onProgress?(
            position.isNumeric ? max(0, position.value) : 0,
            duration.isNumeric ? max(0, duration.value) : 0,
            player.timeControlStatus != .paused,
            player.timeControlStatus == .playing && pendingSeek == nil
        )
    }

    // The system interpolates elapsed time between playback changes.
    private func publish() {
        defer { reportProgress() }
        guard let item = player.currentItem, var info = nowPlaying.nowPlayingInfo else { return }
        let position = pendingSeek?.target ?? item.currentTime()
        if position.isNumeric {
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = max(0, (position - clipStart).seconds)
        }
        let duration = endTime(item) - clipStart
        if duration.isNumeric {
            info[MPMediaItemPropertyPlaybackDuration] = max(0, duration.seconds)
        }
        info[MPNowPlayingInfoPropertyPlaybackRate] =
            player.timeControlStatus == .playing ? player.rate : 0
        nowPlaying.nowPlayingInfo = info
    }

    private func registerCommands() {
        let commands = MPRemoteCommandCenter.shared()
        bind(commands.playCommand) { audio, _ in audio.resume() }
        bind(commands.pauseCommand) { audio, _ in audio.pause() }
        bind(commands.togglePlayPauseCommand) { audio, _ in
            if audio.player.timeControlStatus == .paused { audio.resume() } else { audio.pause() }
        }
        bind(commands.nextTrackCommand) { audio, _ in audio.onNext?() }
        bind(commands.previousTrackCommand) { audio, _ in audio.onPrevious?() }
        bind(commands.changePlaybackPositionCommand) { audio, event in
            guard let seek = event as? MPChangePlaybackPositionCommandEvent else { return }
            let time = CMTime(seconds: seek.positionTime, preferredTimescale: Self.milliseconds)
            if time.isNumeric { audio.seek(positionMs: time.value) }
        }
    }

    private func bind(
        _ command: MPRemoteCommand, action: @escaping (AudioPlayer, MPRemoteCommandEvent) -> Void
    ) {
        command.isEnabled = true
        let target = command.addTarget { [weak self, weak item = player.currentItem] event in
            guard let self, let item else { return .noActionableNowPlayingItem }
            DispatchQueue.main.async {
                guard self.player.currentItem === item else { return }
                action(self, event)
            }
            return .success
        }
        AnyCancellable { command.removeTarget(target) }.store(in: &subscriptions)
    }
}
