package bot.seira.companion.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private const val STROKE_WIDTH = 1.85f

private fun strokeIcon(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        for (path in paths) {
            addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE_WIDTH,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

private const val PHONE =
    "M5 4h3l2 5-2.5 1.5a11 11 0 0 0 6 6L15 14l5 2v3a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2Z"
private const val MIC =
    "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3Z M5 11a7 7 0 0 0 14 0 M12 18v3"
private const val FLASHLIGHT =
    "M8 3h8v4l-2 2.5V20a1.5 1.5 0 0 1-1.5 1.5h-1A1.5 1.5 0 0 1 10 20V9.5L8 7Z M12 13v2"
private const val SLASH = "M3 3l18 18"

/** Stroke-only 24 dp icons. Tint them with `Icon(tint = ...)`. */
object SeiraIcons {
    val AudioLines = strokeIcon("AudioLines", "M3 10v4 M7 7v10 M12 4v16 M17 8v8 M21 11v2")
    val PenSquare = strokeIcon(
        "PenSquare",
        "M12 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-6",
        "M17.5 3.5a2.1 2.1 0 0 1 3 3L12 15l-4 1 1-4Z",
    )
    val Search = strokeIcon("Search", "M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14Z", "M20 20l-4.2-4.2")
    val Plus = strokeIcon("Plus", "M12 5v14 M5 12h14")
    val X = strokeIcon("X", "M6 6l12 12 M18 6L6 18")
    val ChevronLeft = strokeIcon("ChevronLeft", "M15 5l-7 7 7 7")
    val ChevronRight = strokeIcon("ChevronRight", "M9 5l7 7-7 7")
    val ChevronDown = strokeIcon("ChevronDown", "M5 9l7 7 7-7")
    val ChevronUp = strokeIcon("ChevronUp", "M5 15l7-7 7 7")
    val Circle = strokeIcon("Circle", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18")
    val Phone = strokeIcon("Phone", PHONE)
    val PhoneOff = strokeIcon("PhoneOff", PHONE, SLASH)
    val Mic = strokeIcon("Mic", MIC)
    val MicOff = strokeIcon("MicOff", MIC, SLASH)
    val Volume2 = strokeIcon(
        "Volume2",
        "M4 9v6h4l5 4V5L8 9Z",
        "M16.5 8.5a5 5 0 0 1 0 7 M19 6a8.5 8.5 0 0 1 0 12",
    )
    val VolumeOff = strokeIcon("VolumeOff", "M4 9v6h4l5 4V5L8 9Z", SLASH)
    val Captions = strokeIcon(
        "Captions",
        "M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Z",
        "M10.5 10a2 2 0 1 0 0 4 M17 10a2 2 0 1 0 0 4",
    )
    val Camera = strokeIcon(
        "Camera",
        "M4 8h3l1.5-2h7L17 8h3a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1Z",
        "M12 10.5a3.5 3.5 0 1 0 0 7 3.5 3.5 0 1 0 0-7Z",
    )
    val Image = strokeIcon(
        "Image",
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z",
        "M8.5 7.5a1.5 1.5 0 1 0 0 3 1.5 1.5 0 1 0 0-3Z",
        "M21 15l-5-5L5 21",
    )
    val File = strokeIcon("File", "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8Z", "M14 3v5h5")
    val Folder = strokeIcon("Folder", "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2Z")
    val CalendarClock = strokeIcon(
        "CalendarClock",
        "M8 3v3 M16 3v3 M4 9h16 M20 11V7a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h5",
        "M17 14a4 4 0 1 0 0 8 4 4 0 1 0 0-8Z",
        "M17 16v2l1.2 1",
    )
    val Monitor = strokeIcon(
        "Monitor",
        "M4 4h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Z",
        "M8 20h8 M12 16v4",
    )
    val Lock = strokeIcon(
        "Lock",
        "M6 11h12a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1Z",
        "M8 11V7a4 4 0 0 1 8 0v4",
    )
    val Flashlight = strokeIcon("Flashlight", FLASHLIGHT)
    val FlashlightOff = strokeIcon("FlashlightOff", FLASHLIGHT, SLASH)
    val Check = strokeIcon("Check", "M5 12.5l4.5 4.5L19 7.5")
    val EyeOff = strokeIcon(
        "EyeOff",
        "M10.73 5.08A10.74 10.74 0 0 1 21.94 11.65a1 1 0 0 1 0 .7 10.75 10.75 0 0 1-1.44 2.49",
        "M14.08 14.16a3 3 0 0 1-4.24-4.24",
        "M17.48 17.5A10.75 10.75 0 0 1 2.06 12.35a1 1 0 0 1 0-.7 10.75 10.75 0 0 1 4.45-5.14",
        "M2 2l20 20",
    )
    val Play = strokeIcon("Play", "M7 4.5l12 7.5-12 7.5V4.5Z")
    val Target = strokeIcon(
        "Target",
        "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18Z",
        "M12 7a5 5 0 1 0 0 10a5 5 0 1 0 0-10Z",
        "M12 11a1 1 0 1 0 0 2a1 1 0 1 0 0-2Z",
    )
    val GraduationCap = strokeIcon(
        "GraduationCap",
        "M22 10L12 5 2 10l10 5 10-5Z",
        "M6 12v5c3 3 9 3 12 0v-5",
        "M22 10v6",
    )
    val Lightbulb = strokeIcon(
        "Lightbulb",
        "M15 14c.2-1 .7-1.7 1.5-2.5 1-.9 1.5-2.2 1.5-3.5A6 6 0 0 0 6 8c0 1 .2 2.2 1.5 3.5.7.7 1.3 1.5 1.5 2.5",
        "M9 18h6",
        "M10 22h4",
    )
    val Sun = strokeIcon(
        "Sun",
        "M12 8a4 4 0 1 0 0 8 4 4 0 1 0 0-8Z",
        "M12 2.5v2 M12 19.5v2 M2.5 12h2 M19.5 12h2 M5.3 5.3l1.4 1.4 M17.3 17.3l1.4 1.4 M5.3 18.7l1.4-1.4 M17.3 6.7l1.4-1.4",
    )
    val Moon = strokeIcon("Moon", "M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5Z")
    val Smartphone = strokeIcon(
        "Smartphone",
        "M8 2.5h8a2 2 0 0 1 2 2v15a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2v-15a2 2 0 0 1 2-2Z",
        "M11 18.5h2",
    )
    val User = strokeIcon("User", "M12 4a4 4 0 1 0 0 8 4 4 0 1 0 0-8Z", "M4.5 20.5a7.5 7.5 0 0 1 15 0")
    val LogOut = strokeIcon("LogOut", "M9 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h3", "M16 8l4 4-4 4 M20 12H9")
    val Bell = strokeIcon("Bell", "M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15Z", "M10 21h4")
    val Shield = strokeIcon("Shield", "M12 3l7.5 3v5.5c0 4.5-3 7.8-7.5 9.5-4.5-1.7-7.5-5-7.5-9.5V6Z")
    val ArrowLeftRight = strokeIcon("ArrowLeftRight", "M8 3L4 7l4 4 M4 7h16", "M16 21l4-4-4-4 M20 17H4")
    val Download = strokeIcon("Download", "M12 4v11 M7 10.5l5 5 5-5 M5 20h14")
    val Laptop = strokeIcon(
        "Laptop",
        "M5 5h14a1 1 0 0 1 1 1v9H4V6a1 1 0 0 1 1-1Z",
        "M2.5 19h19",
    )

    val BarChart = strokeIcon("BarChart", "M5 20V11 M12 20V4 M19 20v-6")
    val Menu = strokeIcon("Menu", "M4 7h16 M4 12h16 M4 17h16")
    val MessageCircle = strokeIcon("MessageCircle", "M21 11.5a8.4 8.4 0 0 1-12.4 7.4L3.5 20.5l1.6-4.6A8.4 8.4 0 1 1 21 11.5Z")
    val Inbox = strokeIcon("Inbox", "M3.5 13H8l1.5 3h5l1.5-3h4.5 M5.5 5h13l2.5 8v5.5H3V13Z")
    val Clock = strokeIcon("Clock", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z", "M12 7.5V12l3 2")
    val Users = strokeIcon(
        "Users",
        "M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7Z",
        "M3 20a6 6 0 0 1 12 0 M16 4.5a3.5 3.5 0 0 1 0 6.5 M18 14.5a6 6 0 0 1 3 5.5",
    )
    val Network = strokeIcon("Network", "M9 4h6v5H9Z M3 15h6v5H3Z M15 15h6v5h-6Z M12 9v3 M6 15v-3h12v3")
    val BookMarked = strokeIcon("BookMarked", "M5 4h10a4 4 0 0 1 4 4v12H9a4 4 0 0 1-4-4Z", "M5 16a4 4 0 0 1 4-4h10")
    val Sparkles = strokeIcon(
        "Sparkles",
        "M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8Z",
        "M19 3v4 M17 5h4 M19 17v4 M17 19h4",
    )
    val Info = strokeIcon("Info", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z", "M12 11v5 M12 8v.01")
    val Calendar = strokeIcon("Calendar", "M4 6h16v14H4Z M4 10h16 M8 3v5 M16 3v5")
    val Sliders = strokeIcon("Sliders", "M4 7h9 M17 7h3 M4 17h3 M11 17h9 M15 5v4 M9 15v4")
    val Plug = strokeIcon("Plug", "M9 3v5 M15 3v5 M6 8h12v3a6 6 0 0 1-12 0Z M12 17v4")
    val Warning = strokeIcon("Warning", "M12 4l9 16H3Z", "M12 10v4 M12 17v.01")
    val Gauge = strokeIcon("Gauge", "M4.5 17a8.5 8.5 0 1 1 15 0", "M12 15l4-5")
    val Globe = strokeIcon(
        "Globe",
        "M12 2a10 10 0 1 0 0 20 10 10 0 1 0 0-20Z",
        "M2 12h20",
        "M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10Z",
    )
    val MapPin = strokeIcon(
        "MapPin",
        "M12 21.5c-4.5-4-7.5-7.6-7.5-11.3a7.5 7.5 0 0 1 15 0c0 3.7-3 7.3-7.5 11.3Z",
        "M12 7.5a2.7 2.7 0 1 0 0 5.4a2.7 2.7 0 1 0 0-5.4Z",
    )
    val MoreHorizontal = strokeIcon(
        "MoreHorizontal",
        "M6 11.2a.8.8 0 1 0 0 1.6.8.8 0 1 0 0-1.6Z",
        "M12 11.2a.8.8 0 1 0 0 1.6.8.8 0 1 0 0-1.6Z",
        "M18 11.2a.8.8 0 1 0 0 1.6.8.8 0 1 0 0-1.6Z",
    )

    val TextFormat = strokeIcon("TextFormat", "M3 18L8 6l5 12 M4.7 14h6.6", "M18 11a3 3.5 0 1 0 0 7a3 3.5 0 1 0 0-7Z M21 11v7")
    val Bold = strokeIcon("Bold", "M7 12h7a4 4 0 0 1 0 8H7V4h6a4 4 0 0 1 0 8")
    val Italic = strokeIcon("Italic", "M19 4h-9 M14 20H5 M15 4L9 20")
    val Code = strokeIcon("Code", "M16 18l6-6-6-6 M8 6l-6 6 6 6")
    val CodeBlock = strokeIcon(
        "CodeBlock",
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z",
        "M10 9l-3 3 3 3 M14 9l3 3-3 3",
    )
    val Quote = strokeIcon("Quote", "M4 5v14 M9 7h11 M9 12h11 M9 17h7")
    val BulletList = strokeIcon("BulletList", "M9 6h11 M9 12h11 M9 18h11 M4 6v.01 M4 12v.01 M4 18v.01")
    val Link = strokeIcon(
        "Link",
        "M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7L11.8 5.2",
        "M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.7-1.7",
    )

    val all: List<ImageVector> by lazy {
        listOf(
            AudioLines, PenSquare, Search, Plus, X, ChevronLeft, ChevronRight, ChevronDown,
            Phone, PhoneOff, Mic, MicOff, Volume2, VolumeOff, Captions, Camera, Image, File, CalendarClock,
            Monitor, Flashlight, FlashlightOff, Check, Sun, Moon, Smartphone, User, LogOut,
            Bell, Shield, ArrowLeftRight, Download, Laptop, BarChart, Menu, MessageCircle, Inbox, Clock, Users, Network,
            BookMarked, Sparkles, Info, Calendar, Sliders, Plug, Gauge, MoreHorizontal, Warning, Globe,
            MapPin,
            TextFormat, Bold, Italic, Code, CodeBlock, Quote, BulletList, Link,
        )
    }
}
