package com.ultikits.testfixtures.livereplacement;

/** Drives one copy of the fixture module, whichever class loader defined it. */
public interface ModuleCopy {
    /** The stored amount, or -1 without a row. */
    int amount();

    void store(int amount);
}
