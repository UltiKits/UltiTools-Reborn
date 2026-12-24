/**
 * Stand-ins for unit tests that construct a service themselves, without starting UltiTools.
 * Where the framework has an implementation, the stand-in uses it and replaces only its surroundings,
 * so that a test sees the same behavior as a server. Each class says what it does not reproduce.
 */
@ApiStatus.Experimental
package com.ultikits.ultitools.testkit.doubles;

import org.jetbrains.annotations.ApiStatus;
