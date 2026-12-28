package com.ultikits.ultitools.ui;

import org.jetbrains.annotations.ApiStatus;

/**
 * Button meaning. Themes choose the colors. Keep essential information in the label.
 * The set of constants may grow in a 7.x minor release. Include a {@code default} branch in switches.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public enum Tone {
    DEFAULT, PRIMARY, SUCCESS, WARNING, DANGER, INFO
}
