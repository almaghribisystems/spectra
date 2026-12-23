package com.almaghribisystems.spectra.data.googletv

import com.almaghribisystems.spectra.data.googletv.remote.RemoteKeyCode

enum class RemoteKey(
    val displayName: String,
    val protoKeyCode: RemoteKeyCode,
    val androidKeyCode: Int
) {
    DPAD_UP("Up", RemoteKeyCode.KEYCODE_DPAD_UP, 19),
    DPAD_DOWN("Down", RemoteKeyCode.KEYCODE_DPAD_DOWN, 20),
    DPAD_LEFT("Left", RemoteKeyCode.KEYCODE_DPAD_LEFT, 21),
    DPAD_RIGHT("Right", RemoteKeyCode.KEYCODE_DPAD_RIGHT, 22),
    DPAD_CENTER("Select", RemoteKeyCode.KEYCODE_DPAD_CENTER, 23),
    BACK("Back", RemoteKeyCode.KEYCODE_BACK, 4),
    HOME("Home", RemoteKeyCode.KEYCODE_HOME, 3),
    POWER("Power", RemoteKeyCode.KEYCODE_POWER, 26),
    VOLUME_UP("Volume Up", RemoteKeyCode.KEYCODE_VOLUME_UP, 24),
    VOLUME_DOWN("Volume Down", RemoteKeyCode.KEYCODE_VOLUME_DOWN, 25),
    VOLUME_MUTE("Mute", RemoteKeyCode.KEYCODE_VOLUME_MUTE, 164),
    SEARCH("Assistant", RemoteKeyCode.KEYCODE_SEARCH, 84),
    TV_INPUT("Input", RemoteKeyCode.KEYCODE_TV_INPUT, 178),
    MENU("Menu", RemoteKeyCode.KEYCODE_MENU, 82),
    SETTINGS("Settings", RemoteKeyCode.KEYCODE_SETTINGS, 176),
    BACKSPACE("Backspace", RemoteKeyCode.KEYCODE_DEL, 67),
    ENTER("Enter", RemoteKeyCode.KEYCODE_ENTER, 66),
    MEDIA_PLAY_PAUSE("Play/Pause", RemoteKeyCode.KEYCODE_MEDIA_PLAY_PAUSE, 85),
    MEDIA_NEXT("Next", RemoteKeyCode.KEYCODE_MEDIA_NEXT, 87),
    MEDIA_PREVIOUS("Previous", RemoteKeyCode.KEYCODE_MEDIA_PREVIOUS, 88),
    MEDIA_REWIND("Rewind", RemoteKeyCode.KEYCODE_MEDIA_REWIND, 89),
    MEDIA_FAST_FORWARD("Fast Forward", RemoteKeyCode.KEYCODE_MEDIA_FAST_FORWARD, 90),
    INFO("Info", RemoteKeyCode.KEYCODE_INFO, 165),
    CHANNEL_UP("Channel Up", RemoteKeyCode.KEYCODE_CHANNEL_UP, 166),
    CHANNEL_DOWN("Channel Down", RemoteKeyCode.KEYCODE_CHANNEL_DOWN, 167),
    DIGIT_0("0", RemoteKeyCode.KEYCODE_0, 7),
    DIGIT_1("1", RemoteKeyCode.KEYCODE_1, 8),
    DIGIT_2("2", RemoteKeyCode.KEYCODE_2, 9),
    DIGIT_3("3", RemoteKeyCode.KEYCODE_3, 10),
    DIGIT_4("4", RemoteKeyCode.KEYCODE_4, 11),
    DIGIT_5("5", RemoteKeyCode.KEYCODE_5, 12),
    DIGIT_6("6", RemoteKeyCode.KEYCODE_6, 13),
    DIGIT_7("7", RemoteKeyCode.KEYCODE_7, 14),
    DIGIT_8("8", RemoteKeyCode.KEYCODE_8, 15),
    DIGIT_9("9", RemoteKeyCode.KEYCODE_9, 16)
}
