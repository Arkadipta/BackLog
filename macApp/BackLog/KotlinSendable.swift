import BackLogCore

// Kotlin classes reach Swift as plain ObjC classes, which Swift 6 treats as
// non-Sendable, so passing one across actors (a SKIE `async` method's
// receiver or result) is a "sending risks data race" error. Declare the
// thread-safe and immutable shared types here, one line per type.

// An immutable data class, returned from an async function to the main actor.
extension DatabaseStatus: @retroactive @unchecked Sendable {}

// Repositories (1.4): every write runs under one lock in the shared core, so
// they're safe to call from any actor. Their inputs and results are immutable.
extension TaskRepository: @retroactive @unchecked Sendable {}
extension ListRepository: @retroactive @unchecked Sendable {}
extension UndoRepository: @retroactive @unchecked Sendable {}
extension UndoSet: @retroactive @unchecked Sendable {}
extension Created: @retroactive @unchecked Sendable {}
extension Completion: @retroactive @unchecked Sendable {}
extension TaskDraft: @retroactive @unchecked Sendable {}
