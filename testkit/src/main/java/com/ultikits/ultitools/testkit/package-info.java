/**
 * Optional testing support for UltiTools module authors and external plugin developers.
 * In {@link UltiToolsTest}, list module classes in {@code value} and ordinary Paper plugins
 * that call {@code UltiToolsAPI.connect(this)} in {@code externalPlugins}. Bean replacements
 * and configuration overrides target listed modules only.
 * The first version of this test kit is experimental; its API may change in a minor release.
 */
@ApiStatus.Experimental
package com.ultikits.ultitools.testkit;

import org.jetbrains.annotations.ApiStatus;
