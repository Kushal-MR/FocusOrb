package com.kushal.focusorb.sync.core

import java.util.UUID

/** The name of a session in the archive. The watch knows it too, because the session's star gets its shape from it. */
fun sessionUuid(id: Long): String = UUID.nameUUIDFromBytes("focusorb:watch-session:$id".toByteArray()).toString()
