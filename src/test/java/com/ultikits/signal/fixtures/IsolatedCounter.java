package com.ultikits.signal.fixtures;

/**
 * Minimal object fixture for the cross-class-loader observation test. It deliberately references
 * only JDK types so an isolated loader can load it without the framework on its parent path.
 */
public class IsolatedCounter {

    private int value;

    public IsolatedCounter() {
    }

    public int value() {
        return value;
    }

    public void setValue(int value) {
        this.value = value;
    }
}
