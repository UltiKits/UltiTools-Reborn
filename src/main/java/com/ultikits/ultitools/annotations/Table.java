package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Table annotation. Marks a class as a persisted data table.
 *
 * @author wisdomme
 * @version 1.0.0
 * @see <a href="https://dev.ultikits.com/guide/essentials/data/entities#table">@Table</a>
 */
@Target({ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface Table {
    /**
     * @return Data table/file name
     */
    String value();
}
