package com.backlog.diagnostics

/**
 * One row of a synced table as [com.backlog.LocalData.dump] gives it: every
 * synced field, local-only columns left out. Two devices that have exchanged
 * all their changes hold equal lists of rows (3.4's convergence check).
 */
data class DumpedRow(val table: String, val id: String, val fields: List<DumpedField>) {
    /** The field named [name], or null if the table has none. */
    operator fun get(name: String): DumpedField? = fields.firstOrNull { it.name == name }

    /** `table id name=json@hlc …`, one line, as the shared tests print a dump. */
    override fun toString() = "$table $id ${fields.joinToString(" ")}"
}

/**
 * A field's value as its JSON text (`"\"Buy milk\""`, `3`, `null`), and the
 * HLC of the edit that set it, in D11's form. A field never written carries
 * the zero stamp.
 */
data class DumpedField(val name: String, val json: String, val hlc: String) {
    override fun toString() = "$name=$json@$hlc"
}
