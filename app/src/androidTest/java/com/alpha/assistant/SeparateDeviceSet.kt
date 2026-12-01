package com.alpha.assistant

/**
 * A test that needs a real camera, a network change, or a system picker, named in [needs]. A full suite run (`run.py suite` with no
 * targets) leaves it out, and it runs on a device set up for that need (plan 2026-12-01, stage S0).
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class SeparateDeviceSet(val needs: String)
