package blue.catbird.services.mls

enum class SystemMessageType(val value: String) {
    MEMBER_JOINED("memberJoined"),
    MEMBER_LEFT("memberLeft"),
    MEMBER_REMOVED("memberRemoved"),
    MEMBER_KICKED("memberKicked"),
    EPOCH_ROTATED("epochRotated"),
    GROUP_CREATED("groupCreated"),
    ADMIN_PROMOTED("adminPromoted"),
    DEVICE_ADDED("deviceAdded"),
    INFO_MESSAGE("infoMessage");

    companion object {
        fun fromValue(value: String): SystemMessageType? =
            entries.find { it.value == value }
    }
}
