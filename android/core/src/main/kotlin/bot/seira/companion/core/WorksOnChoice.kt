package bot.seira.companion.core

data class WorksOnOffer(val withoutComputer: Boolean, val ownServer: Boolean)

sealed interface WorksOnRefusal {
    data object Forbidden : WorksOnRefusal
    data class Server(val sentence: String) : WorksOnRefusal
    data object Failed : WorksOnRefusal
}

sealed interface WorksOnResult {
    data class Changed(val bot: Bot) : WorksOnResult
    data class Refused(val reason: WorksOnRefusal) : WorksOnResult
}

/** Where a bot works. [OWN_SERVER] is the cloud desktop on the person's own server. */
enum class WorksOnPlace { AUTO, CLOUD_DESKTOP, OWN_SERVER, PRIVATE_DESKTOP, THIS_COMPUTER, BROWSER, OFF }

/** The Works on row of the + sheet and the choices behind it. */
data class WorksOnRow(
    val place: WorksOnPlace,
    /** False on a phone that may only read the value. */
    val canChange: Boolean,
    /** The bot works now: the choices stay in view and are off. */
    val working: Boolean,
    /** Both are false on a phone that may only read the value. */
    val offer: WorksOnOffer,
    /** The thread is pinned to a place that no change from a phone moves, except while the bot is off. */
    val keepsPlace: Boolean = false,
)

/** Where a phone that may administer can move a bot. */
object WorksOnChoice {
    private const val NOT_SET_UP = "cc-not-set-up"

    fun isNotice(tool: ToolActivity): Boolean =
        (tool.notice == true && tool.place?.state == NOT_SET_UP) || CloudComputerNotice.matches(tool)

    /** The newest notice row the transcript draws. */
    fun noticeMessageId(messages: List<Message>): String? {
        val repeated = CloudComputerNotice.repeatedIds(messages)
        return messages.lastOrNull {
            it.kind == Message.Kind.ACTIVITY && it.id !in repeated && it.tool?.let(::isNotice) == true
        }?.id
    }

    fun ownServerReady(bot: Bot?, config: ConfigStatus?): Boolean =
        !bot?.vpsAlias.isNullOrBlank() || config?.vps?.configured == true

    fun offer(
        canAdminister: Boolean,
        running: Boolean,
        computer: String?,
        cloudBackend: String?,
        ownServerReady: Boolean,
        phoneWorksOn: Boolean?,
    ): WorksOnOffer? {
        if (!canAdminister || running || phoneWorksOn != true) return null
        val onOwnServer = computer == "cloud" && cloudBackend == "vps"
        val offer = WorksOnOffer(
            withoutComputer = computer != "off",
            ownServer = ownServerReady && !onOwnServer,
        )
        return offer.takeIf { it.withoutComputer || it.ownServer }
    }

    /** Null for a value that a newer computer added. A place that the person pinned to the thread wins over the bot's own. */
    fun place(computer: String?, cloudBackend: String?, pinned: String? = null): WorksOnPlace? =
        when (effectiveComputer(computer, pinned)) {
            null, "auto" -> WorksOnPlace.AUTO
            "cloud" -> if (cloudBackend == "vps") WorksOnPlace.OWN_SERVER else WorksOnPlace.CLOUD_DESKTOP
            "vm" -> WorksOnPlace.PRIVATE_DESKTOP
            "local" -> WorksOnPlace.THIS_COMPUTER
            "browser" -> WorksOnPlace.BROWSER
            "off" -> WorksOnPlace.OFF
            else -> null
        }

    /** Null when the value has no name on this phone. [bot] is the bot's own record, with all its threads. */
    fun row(bot: Bot, threadId: String, canAdminister: Boolean, editPending: Boolean, config: ConfigStatus?): WorksOnRow? {
        val task = bot.tasks?.firstOrNull { it.threadId == threadId }
        val pinned = task?.surface?.takeIf { task.surfaceAuto != true }
        val shown = place(bot.computer, bot.cloudBackend, pinned) ?: return null
        val choices = offer(
            canAdminister, running = false, effectiveComputer(bot.computer, pinned), bot.cloudBackend,
            ownServerReady(bot, config), config?.phoneWorksOn,
        )
        // The bot's own server is a cloud desktop: a thread pinned to another place does not move there.
        val keepsPlace = pinned != null && pinned != "cloud"
        return WorksOnRow(
            place = shown,
            canChange = canAdminister && config?.phoneWorksOn == true,
            working = editPending || bot.busy == true || bot.tasks.orEmpty().any { it.busy == true },
            offer = WorksOnOffer(
                withoutComputer = choices?.withoutComputer == true,
                ownServer = choices?.ownServer == true && (!keepsPlace || bot.computer == "off"),
            ),
            keepsPlace = keepsPlace,
        )
    }

    /** Off is for the whole bot, so no pin wins over it. */
    private fun effectiveComputer(computer: String?, pinned: String?): String? =
        if (computer == "off") computer else pinned ?: computer

    fun refusal(error: Throwable): WorksOnRefusal {
        val status = error as? APIError.Status ?: return WorksOnRefusal.Failed
        if (status.code == 403) return WorksOnRefusal.Forbidden
        val sentence = status.serverMessage?.takeIf { it.isNotBlank() } ?: return WorksOnRefusal.Failed
        return WorksOnRefusal.Server(sentence)
    }
}
