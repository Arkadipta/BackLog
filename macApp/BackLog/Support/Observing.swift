import BackLogCore

/// Runs `body` for every value of a Kotlin Flow until the returned task is
/// cancelled or `owner` goes away. It's concrete on SKIE's Flow type, because
/// iterating a generic `AsyncSequence` on the main actor isn't data-race safe.
@MainActor
func observe<Owner: AnyObject & Sendable, Value>(
    _ flow: SkieSwiftFlow<Value>,
    for owner: Owner,
    _ body: @escaping @MainActor (Owner, Value) -> Void
) -> Task<Void, Never> {
    Task { @MainActor [weak owner] in
        for await value in flow {
            guard let owner, !Task.isCancelled else { return }
            body(owner, value)
        }
    }
}

/// The same for a Flow that can emit null, which is a SKIE type of its own.
@MainActor
func observe<Owner: AnyObject & Sendable, Value>(
    _ flow: SkieSwiftOptionalFlow<Value>,
    for owner: Owner,
    _ body: @escaping @MainActor (Owner, Value?) -> Void
) -> Task<Void, Never> {
    Task { @MainActor [weak owner] in
        for await value in flow {
            guard let owner, !Task.isCancelled else { return }
            body(owner, value)
        }
    }
}

/// The same for a StateFlow, such as the sync engine's status.
@MainActor
func observe<Owner: AnyObject & Sendable, Value>(
    _ flow: SkieSwiftStateFlow<Value>,
    for owner: Owner,
    _ body: @escaping @MainActor (Owner, Value) -> Void
) -> Task<Void, Never> {
    Task { @MainActor [weak owner] in
        for await value in flow {
            guard let owner, !Task.isCancelled else { return }
            body(owner, value)
        }
    }
}
