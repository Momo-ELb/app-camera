package be.elbejjati.camera.diagnostic.di

import android.content.Context
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.engine.Journal
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.ProbePlan
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.phone.AccessoryScan
import be.elbejjati.camera.diagnostic.phone.FileReportExporter
import be.elbejjati.camera.diagnostic.phone.LaunchWatch
import be.elbejjati.camera.diagnostic.phone.PhoneIdentity
import be.elbejjati.camera.diagnostic.phone.ReportExporter
import be.elbejjati.camera.diagnostic.phone.SystemAccessoryScan
import be.elbejjati.camera.diagnostic.phone.SystemLaunchWatch
import be.elbejjati.camera.diagnostic.probes.DiagnosticPlan
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton

/** Fil d'exécution des tests et des fichiers. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class Background

/** Où le diagnostic garde ses mesures. */
@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    @Provides
    @Singleton
    fun journal(@ApplicationContext context: Context) = Journal(File(context.filesDir, "diagnostic/journal.jsonl"))

    @Provides
    @Singleton
    fun files(@ApplicationContext context: Context) = MeasureFiles(File(context.filesDir, "diagnostic/mesures"))

    @Provides
    @Singleton
    fun runner(journal: Journal) = ProbeRunner(journal, SystemClock::elapsedRealtime)
}

/** Ce qui touche au vrai téléphone : remplacé par des doublures dans les tests d'écran. */
@Module
@InstallIn(SingletonComponent::class)
object PhoneModule {
    @Provides
    @Singleton
    fun plan(@ApplicationContext context: Context, lab: CameraLab, files: MeasureFiles): ProbePlan = DiagnosticPlan(context, lab, files)

    @Provides
    fun identity(): PhoneIdentity = PhoneIdentity.current()

    @Provides
    fun launchWatch(watch: SystemLaunchWatch): LaunchWatch = watch

    @Provides
    fun accessories(scan: SystemAccessoryScan): AccessoryScan = scan

    @Provides
    fun exporter(exporter: FileReportExporter): ReportExporter = exporter

    @Provides
    @Background
    fun background(): CoroutineDispatcher = Dispatchers.IO
}
