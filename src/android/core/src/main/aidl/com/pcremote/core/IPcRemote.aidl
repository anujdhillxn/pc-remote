package com.pcremote.core;

import com.pcremote.core.IStatus;
import com.pcremote.core.ITunnel;

/** What the PC Remote app offers the apps signed with its key. Failures are IllegalStateException or SecurityException. */
interface IPcRemote {
    /** Finds the desktop, and pairs with it first if needed and mayPair. The tunnel closes if status dies. */
    ITunnel connect(int port, IStatus status, boolean mayPair);
}
