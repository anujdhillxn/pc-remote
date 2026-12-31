package com.pcremote.core;

interface ITunnel {
    String desktop();
    /** One end of a socket pair whose other end is a new connection to the desktop port. */
    ParcelFileDescriptor open();
    void close();
}
