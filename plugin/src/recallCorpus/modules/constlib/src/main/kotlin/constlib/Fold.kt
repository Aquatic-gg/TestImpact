// recall-scenario: compile-only-inline
package constlib

inline fun fold(value: Int, step: Int): Int = value - value % step
