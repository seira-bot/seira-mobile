package bot.seira.companion.phoneapps

import android.content.Context
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.PhoneReminder
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer

/**
 * The reminders that bots set on this phone, in one private file that is not part of a backup. One instance per
 * process owns the file.
 */
class PhoneReminderStore(private val file: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, FILE_NAME))

    private val _reminders = MutableStateFlow(read())
    val reminders: StateFlow<List<PhoneReminder>> = _reminders.asStateFlow()

    /** Saves what [change] returns before anyone sees it. A change that throws leaves the list as it was. */
    @Synchronized
    fun update(change: (List<PhoneReminder>) -> List<PhoneReminder>) {
        val next = change(_reminders.value)
        if (next == _reminders.value) return
        write(next)
        _reminders.value = next
    }

    private fun read(): List<PhoneReminder> = try {
        if (file.exists()) CompanionJson.decodeFromString(SERIALIZER, file.readText()) else emptyList()
    } catch (_: IOException) {
        emptyList()
    } catch (_: SerializationException) {
        emptyList()
    }

    private fun write(reminders: List<PhoneReminder>) {
        val draft = File(file.parentFile, "${file.name}.new")
        draft.writeText(CompanionJson.encodeToString(SERIALIZER, reminders))
        if (!draft.renameTo(file)) throw IOException("The reminders were not saved.")
    }

    private companion object {
        const val FILE_NAME = "phone_reminders.json"
        val SERIALIZER = ListSerializer(PhoneReminder.serializer())
    }
}
