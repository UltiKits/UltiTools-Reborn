package com.ultikits.ultitools.interfaces;

/**
 * Cacheable data operation interface.
 *
 * @author wisdomme
 * @version 1.0.0
 */
public interface Cached {

    /**
     * Persist cache object.
     */
    void flush();

    /**
     * Run backend-specific cleanup. JSON checkpoints apply recorded deletions directly.
     */
    void gc();
}
