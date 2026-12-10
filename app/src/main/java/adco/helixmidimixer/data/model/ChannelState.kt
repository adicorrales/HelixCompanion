package adco.helixmidimixer.data.model

data class ChannelState(
    val group: OutputGroup,
    val channelIndex: Int,
    val customName: String? = null,
    val volume: Int = 0,
    val pan: Int = 64,
    val isMuted: Boolean = false,
    val isSoloed: Boolean = false,
    val homeRoute: HomeRoute = HomeRoute.ROUTE_1A
) {
    val config: ChannelConfig
        get() = ChannelConfig.getConfigForIndex(channelIndex)

    val effectiveName: String
        get() = customName?.ifBlank { null } ?: config.defaultName

    /** Fixed hardware-style tag shown in the channel header. */
    val headerTag: String
        get() = config.headerTag
}

/** Fixed hardware-style tag, independent of the editable display name. */
val ChannelConfig.headerTag: String
    get() = when (type) {
        ChannelType.HOME -> "HOME"
        ChannelType.ROUTE -> when (index) {
            1 -> "P 1A"
            2 -> "P 1B"
            3 -> "P 2A"
            4 -> "P 2B"
            else -> defaultName.uppercase()
        }
        ChannelType.SONG_MASTER -> "MASTER"
        ChannelType.SONG_CHANNEL -> "TR ${index - 5}"
        ChannelType.CLICK -> "CLICK"
        ChannelType.COUNT_IN -> "COUNT IN"
        ChannelType.USB_IN -> "USB IN"
        ChannelType.BT_IN -> "BT IN"
        ChannelType.AUX_IN -> "AUX IN"
    }
