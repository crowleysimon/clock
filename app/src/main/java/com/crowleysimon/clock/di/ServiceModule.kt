package com.crowleysimon.clock.di

import android.app.AlarmManager
import android.content.Context
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.AndroidRinger
import com.crowleysimon.clock.service.AlarmScheduler
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.service.Ringer
import com.crowleysimon.clock.service.ScheduleReconciler
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.clock.status.ClockStatusStore
import com.crowleysimon.clock.timer.DurationClock
import com.crowleysimon.clock.timer.TimerStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The service layer is a set of singletons so ClockService (which owns the
 * foreground notification) and the UI (via ClockConnection) observe the same
 * state machine. ClockConnection stays a plain constructor on purpose.
 */
@Module
@InstallIn(SingletonComponent::class)
object ServiceModule {
    @Provides
    @Singleton
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    @MachineScope
    fun machineScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Provides
    @Singleton
    fun ringer(@ApplicationContext context: Context): Ringer = AndroidRinger(context)

    @Provides
    @Singleton
    fun alarmManager(@ApplicationContext context: Context): AlarmManager =
        context.getSystemService(AlarmManager::class.java)

    @Provides
    @Singleton
    fun alarmScheduler(
        @ApplicationContext context: Context,
        alarmManager: AlarmManager,
        repository: AlarmRepository,
        clock: Clock,
    ): AlarmScheduler = AlarmScheduler(context, alarmManager, repository, clock)

    @Provides
    @Singleton
    fun statusStore(@ApplicationContext context: Context): ClockStatusStore = ClockStatusStore(context)

    @Provides
    @Singleton
    fun stateMachine(
        @MachineScope scope: CoroutineScope,
        clock: Clock,
        ringer: Ringer,
        alarmRepository: AlarmRepository,
        scheduler: AlarmScheduler,
        settings: SettingsStore,
        timerStore: TimerStore,
        statusStore: ClockStatusStore,
        durations: DurationClock,
        reconciler: ScheduleReconciler,
    ): ClockStateMachine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = ringer,
        alarmRepository = alarmRepository,
        scheduler = scheduler,
        settings = settings,
        timerStore = timerStore,
        statusStore = statusStore,
        durations = durations,
        reconciler = reconciler,
    )

    @Provides
    @Singleton
    fun connection(
        @ApplicationContext context: Context,
        machine: ClockStateMachine,
    ): ClockConnection = ClockConnection(context = context, machine = machine)
}
