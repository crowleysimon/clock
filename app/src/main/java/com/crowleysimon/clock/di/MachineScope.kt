package com.crowleysimon.clock.di

import javax.inject.Qualifier

/**
 * Marks the state machine's scope ([Dispatchers.Main.immediate]-bound) so it
 * is distinct from the plain application scope used by the boot receiver.
 */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class MachineScope
