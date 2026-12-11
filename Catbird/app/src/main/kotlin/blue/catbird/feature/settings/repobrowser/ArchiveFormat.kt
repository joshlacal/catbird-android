package blue.catbird.feature.settings.repobrowser

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonPrimitive
import java.io.Writer

internal enum class ArchiveFormat(
    val mime: String,
    val extension: String,
) {
    JSON("application/json", "json"),
    CSV("text/csv", "csv"),
    HTML("text/html", "html"),
}

internal suspend fun RepositoryArchive.writeTo(
    writer: Writer,
    format: ArchiveFormat,
) {
    when (format) {
        ArchiveFormat.JSON -> writer.append("{\"did\":").append(JsonPrimitive(did).toString()).append(",\"records\":[")
        ArchiveFormat.CSV -> writer.append("collection,rkey,cid,createdAt,summary\r\n")
        ArchiveFormat.HTML ->
            writer
                .append("<!doctype html><html><head><meta charset=\"utf-8\"><title>Repository records</title></head><body><h1>")
                .append(escapeHtml(did))
                .append("</h1>")
    }
    records.forEachIndexed { index, row ->
        currentCoroutineContext().ensureActive()
        when (format) {
            ArchiveFormat.JSON -> {
                if (index != 0) writer.append(',')
                writer
                    .append("{\"key\":")
                    .append(JsonPrimitive(row.key).toString())
                    .append(",\"cid\":")
                    .append(JsonPrimitive(row.cid).toString())
                    .append(",\"value\":")
                    .append(recordJson(row.key).toString())
                    .append('}')
            }
            ArchiveFormat.CSV -> {
                val fields = listOf(row.collection, row.key.substringAfter('/'), row.cid, row.date?.toString().orEmpty(), row.summary)
                writer.append(fields.joinToString(",", transform = ::csvCell)).append("\r\n")
            }
            ArchiveFormat.HTML ->
                writer
                    .append("<article><h2>")
                    .append(escapeHtml(row.key))
                    .append("</h2><pre>")
                    .append(escapeHtml(recordJson(row.key).toString()))
                    .append("</pre></article>")
        }
    }
    when (format) {
        ArchiveFormat.JSON -> writer.append("]}")
        ArchiveFormat.CSV -> Unit
        ArchiveFormat.HTML -> writer.append("</body></html>")
    }
}

private fun csvCell(text: String): String {
    val display =
        if (text.trimStart().firstOrNull() in listOf('=', '+', '-', '@') ||
            text.startsWith('\t') ||
            text.startsWith('\r')
        ) {
            "'$text"
        } else {
            text
        }
    return "\"" + display.replace("\"", "\"\"") + "\""
}

private fun escapeHtml(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
