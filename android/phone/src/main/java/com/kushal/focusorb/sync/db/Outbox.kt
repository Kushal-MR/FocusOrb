package com.kushal.focusorb.sync.db

import com.kushal.focusorb.sync.core.*
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Callable

class Outbox(val db: SyncDatabase, private val noBackupDir: File) {
    private val directory = File(noBackupDir, "outbox-bodies")
    val dao = db.dao()
    fun <T> transaction(block: () -> T): T = db.runInTransaction(Callable { block() })

    // Large rows cannot reliably be read back through Android's CursorWindow.
    // Flush the private file before committing the SQLite reference to it.
    private fun spill(bytes: ByteArray): String {
        check(directory.isDirectory || directory.mkdirs())
        val file = File(directory, UUID.randomUUID().toString())
        FileOutputStream(file).use { it.write(bytes); it.fd.sync() }
        return file.name
    }
    fun file(name: String) = File(directory, name)
    // A process can die between file creation and SQL commit, or after a
    // successful upload commits but before unlinking. Only the outbox owns this directory.
    fun cleanUnusedFiles() = transaction {
        val referenced = dao.referencedFiles().toSet()
        directory.listFiles()?.filter { it.name !in referenced }?.forEach { it.delete() }
        Unit
    }

    fun enqueue(json: JSONObject, lane: String) {
        val payload = json.toString()
        val bytes = payload.toByteArray()
        val external = if (bytes.size > BYTE_LIMIT) spill(bytes) else null
        dao.add(Item(type = json.getString("type"), lane = lane,
            payload = payload.takeIf { external == null }, file = external, bytes = bytes.size,
            samples = json.optJSONArray("samples")?.length() ?: 0))
    }

    fun checkpoint(cursor: Cursor, items: List<JSONObject>) = transaction {
        items.forEach { enqueue(it, "health") }
        dao.save(cursor)
    }

    fun next(): Batch? = transaction {
        dao.ready()?.let {
            // Retry preserves frozen bytes, including an indivisible invalid HR record.
            if (dao.exceedsSampleLimit(it.id)) {
                dao.park(it.id, "HR record exceeds 10,000 samples")
                return@transaction it.copy(state = "parked")
            }
            return@transaction it
        }
        val id = UUID.randomUUID().toString()
        val rows = plan(id, dao.candidates())
        if (rows.isEmpty()) return@transaction null
        val selected = dao.selected(rows.first().lane, rows.last().seq)
        val bytes = selected.joinToString(",", prefix(id), "]}") { row ->
            row.payload ?: file(requireNotNull(row.file)).readText()
        }.toByteArray()
        val external = if (bytes.size > BYTE_LIMIT) spill(bytes) else null
        val invalid = rows.first().samples > 10_000
        val batch = Batch(id, bytes.takeIf { external == null }, external,
            if (invalid) "parked" else "ready", System.currentTimeMillis(),
            if (invalid) "HR record exceeds 10,000 samples" else null)
        dao.add(batch)
        dao.assign(id, rows.first().lane, rows.last().seq)
        batch
    }

    fun accept(batch: Batch): Boolean {
        val (files, relieved) = transaction {
            val before = dao.count()
            val names = dao.files(batch.id) + listOfNotNull(batch.file)
            dao.delete(batch.id) // CASCADE removes its assigned items in the same commit.
            dao.save(Status("uploaded", System.currentTimeMillis().toString()))
            dao.save(Status("send_error", ""))
            names to (before > PRESSURE_LIMIT && dao.count() <= PRESSURE_LIMIT)
        }
        files.forEach { file(it).delete() }
        return relieved
    }
}
