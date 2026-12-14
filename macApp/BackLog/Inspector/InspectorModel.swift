import BackLogCore
import Foundation
import Observation

/// The task the inspector shows, and its notes while they're being typed.
/// Writes go through `TasksModel`, like every other task write.
@MainActor @Observable
final class InspectorModel {
    /// Nil while nothing is selected, before the first read, or once the task is deleted.
    private(set) var detail: TaskDetail?
    private(set) var taskId: String?
    /// The notes editor's text. It's saved a moment after typing stops, and
    /// before the inspector shows another task.
    private(set) var notes = ""
    /// Typed but not saved yet.
    var hasUnsavedNotes: Bool { notesTaskId != nil && notes != savedNotes }

    /// The notes group shows the rendered markdown, not the text (5.12).
    /// It stays as chosen from one task to the next.
    var notesPreviewing = false {
        didSet {
            if notesPreviewing, let (taskId, text) = takeUnsavedNotes() {
                Task { await tasks.setNotes(taskId, text) }
            }
        }
    }

    /// How long typing has to pause before the notes are saved.
    @ObservationIgnored var notesSaveDelay: Duration = .milliseconds(700)

    /// The notes as last read or saved.
    @ObservationIgnored private var savedNotes = ""
    /// The task `notes` belongs to; it can outlive `taskId` for an instant.
    @ObservationIgnored private var notesTaskId: String?
    @ObservationIgnored private var pendingSave: Task<Void, Never>?
    private var observation: Task<Void, Never>?
    private let repository: TaskRepository
    private let tasks: TasksModel

    init(repository: TaskRepository, tasks: TasksModel) {
        self.repository = repository
        self.tasks = tasks
    }

    /// Shows this task instead of the last one, saving the last one's notes first.
    func show(_ id: String?) {
        guard id != taskId else { return }
        if let (taskId, text) = takeUnsavedNotes() {
            Task { await tasks.setNotes(taskId, text) }
        }
        observation?.cancel()
        taskId = id
        detail = nil
        notesTaskId = nil
        notes = ""
        savedNotes = ""
        guard let id else { return observation = nil }
        observation = observe(repository.detail(taskId: id), for: self) { $0.receive($1) }
    }

    private func receive(_ detail: TaskDetail?) {
        guard detail == nil || detail?.task.id == taskId else { return }
        self.detail = detail
        guard let task = detail?.task else { return }
        let stored = task.notesMd ?? ""
        // Text being typed wins until it's saved; otherwise follow the database.
        if notesTaskId != task.id || !hasUnsavedNotes {
            notesTaskId = task.id
            notes = stored
        }
        savedNotes = stored
    }

    func editNotes(_ text: String) {
        guard notesTaskId != nil, text != notes else { return }
        notes = text
        pendingSave?.cancel()
        let delay = notesSaveDelay
        pendingSave = Task { [weak self] in
            try? await Task.sleep(for: delay)
            guard !Task.isCancelled, let self else { return }
            // Saving cancels `pendingSave`, which is this task, and a
            // cancelled task's write is cancelled with it.
            pendingSave = nil
            await saveNotes()
        }
    }

    /// Saves typed notes now. Leaving the editor and switching tasks call it.
    func saveNotes() async {
        guard let (id, text) = takeUnsavedNotes() else { return }
        await tasks.setNotes(id, text)
    }

    /// The task and text to save, if there's typing to save, which then counts as saved.
    private func takeUnsavedNotes() -> (String, String)? {
        pendingSave?.cancel()
        pendingSave = nil
        guard let id = notesTaskId, notes != savedNotes else { return nil }
        savedNotes = notes
        return (id, notes)
    }
}
