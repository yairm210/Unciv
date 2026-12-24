package com.unciv.logic.files

import com.badlogic.gdx.Files.FileType
import com.badlogic.gdx.files.FileHandle
import com.unciv.utils.PlatformSpecific

fun FileHandle.renameOrMove(dest: FileHandle) {
    //TODO leverage Java NIO Files.move(src, desc, ATOMIC_MOVE, REPLACE_EXISTING)
    //     when supported by platform (desktop, Android >= API 26)

    // Gdx tries a java rename for Absolute and External, but NOT for Local - rectify that
    if (type() != FileType.Local || !PlatformSpecific.current.hasJavaFileAccess)
        return moveTo(dest)

    // See #5346: renameTo 'unpacks' a source folder if the destination exists and is an
    // empty folder, dropping the name of the source entirely.
    // Safer to ask for a move to the not-yet-existing full resulting path instead.
    if (isDirectory) {
        if (file().renameTo(dest.child(name()).file())) return
    } else {
        if (file().renameTo(dest.file())) return
    }
    moveTo(dest)
}
