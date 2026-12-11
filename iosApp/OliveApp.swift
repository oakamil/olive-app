// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

import SwiftUI
import UIKit

/// Coordinates graceful mount socket teardown across iOS background/foreground/termination transitions.
///
/// Uses `NotificationCenter` with `queue: nil` so UIKit application lifecycle notifications execute
/// synchronously on the posting main thread (preventing `< 1 s` background->foreground races).
private final class MountLifecycleObserver: @unchecked Sendable {
    static let shared = MountLifecycleObserver()

    private final class TaskIdBox: @unchecked Sendable {
        var id: UIBackgroundTaskIdentifier = .invalid
    }

    private static let suspendWaitTimeoutMs: UInt64 = 1500
    private let lock = NSLock()
    private var started = false
    private var suspendTaskId: UIBackgroundTaskIdentifier = .invalid
    private let suspendQueue = DispatchQueue(label: "com.oakamil.olive.mount-suspend", qos: .userInitiated)

    private init() {}

    func start() {
        lock.lock()
        let alreadyStarted = started
        started = true
        lock.unlock()
        if alreadyStarted { return }

        let center = NotificationCenter.default
        center.addObserver(
            forName: UIApplication.didEnterBackgroundNotification,
            object: nil,
            queue: nil
        ) { [weak self] _ in
            self?.handleDidEnterBackground()
        }
        center.addObserver(
            forName: UIApplication.willEnterForegroundNotification,
            object: nil,
            queue: nil
        ) { [weak self] _ in
            self?.handleWillEnterForeground()
        }
        center.addObserver(
            forName: UIApplication.willTerminateNotification,
            object: nil,
            queue: nil
        ) { _ in
            olive_ios_stop_engine()
            olive_ios_stop_hardware_capture()
        }
    }

    private func handleDidEnterBackground() {
        let epoch = olive_ios_begin_suspend_mount()
        if epoch == 0 { return }

        let taskBox = TaskIdBox()
        let newTaskId = UIApplication.shared.beginBackgroundTask(withName: "OliveMountSuspend") { [weak self] in
            self?.endBackgroundTaskIfCurrent(taskBox.id)
        }
        taskBox.id = newTaskId
        guard newTaskId != .invalid else { return }

        let previousTaskId: UIBackgroundTaskIdentifier
        lock.lock()
        previousTaskId = suspendTaskId
        suspendTaskId = newTaskId
        lock.unlock()
        if previousTaskId != .invalid {
            UIApplication.shared.endBackgroundTask(previousTaskId)
        }

        suspendQueue.async { [weak self] in
            _ = olive_ios_wait_mount_suspended(epoch, Self.suspendWaitTimeoutMs)
            self?.endBackgroundTaskIfCurrent(newTaskId)
        }
    }

    private func handleWillEnterForeground() {
        olive_ios_resume_mount()
        let activeTaskId: UIBackgroundTaskIdentifier
        lock.lock()
        activeTaskId = suspendTaskId
        suspendTaskId = .invalid
        lock.unlock()
        if activeTaskId != .invalid {
            UIApplication.shared.endBackgroundTask(activeTaskId)
        }
    }

    private func endBackgroundTaskIfCurrent(_ targetId: UIBackgroundTaskIdentifier) {
        guard targetId != .invalid else { return }
        let shouldEnd: Bool
        lock.lock()
        if suspendTaskId == targetId {
            suspendTaskId = .invalid
            shouldEnd = true
        } else {
            shouldEnd = false
        }
        lock.unlock()
        if shouldEnd {
            if Thread.isMainThread {
                UIApplication.shared.endBackgroundTask(targetId)
            } else {
                DispatchQueue.main.async {
                    UIApplication.shared.endBackgroundTask(targetId)
                }
            }
        }
    }
}

@main
struct OliveApp: App {
    init() {
        MotionService.registerStorageCallbacks()
        MountLifecycleObserver.shared.start()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
