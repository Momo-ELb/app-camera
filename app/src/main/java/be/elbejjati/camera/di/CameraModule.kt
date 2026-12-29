package be.elbejjati.camera.di

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import android.provider.Settings
import be.elbejjati.camera.BuildConfig
import be.elbejjati.camera.data.AppCrashReports
import be.elbejjati.camera.data.Backstage
import be.elbejjati.camera.data.CacheRollStore
import be.elbejjati.camera.data.Clock
import be.elbejjati.camera.data.ContentSettingsFiles
import be.elbejjati.camera.data.CrashReports
import be.elbejjati.camera.data.Feedback
import be.elbejjati.camera.data.FileJournal
import be.elbejjati.camera.data.FileSettingsStore
import be.elbejjati.camera.data.JournalStore
import be.elbejjati.camera.data.MediaPhotoStore
import be.elbejjati.camera.data.MotionSource
import be.elbejjati.camera.data.PhoneFeedback
import be.elbejjati.camera.data.PhoneWatch
import be.elbejjati.camera.data.PhotoStore
import be.elbejjati.camera.data.PlaceSource
import be.elbejjati.camera.data.RollStore
import be.elbejjati.camera.data.SensorMotionSource
import be.elbejjati.camera.data.SettingsFiles
import be.elbejjati.camera.data.SettingsStore
import be.elbejjati.camera.data.SystemBackstage
import be.elbejjati.camera.data.SystemPhoneWatch
import be.elbejjati.camera.data.SystemPlaceSource
import be.elbejjati.camera.data.SystemTime
import be.elbejjati.camera.data.TrialPages
import be.elbejjati.camera.engine.BlazeFaceFinder
import be.elbejjati.camera.engine.Camera2Engine
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.Darkroom
import be.elbejjati.camera.engine.Fusion
import be.elbejjati.camera.engine.Reprinter
import be.elbejjati.camera.engine.Surveyor
import be.elbejjati.camera.engine.Trials
import be.elbejjati.camera.engine.Watchman
import be.elbejjati.camera.engine.ZxingCodeFinder
import be.elbejjati.camera.model.ExifWriter
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

/** Travaux qui vont au bout même si l'écran se ferme, comme l'enregistrement d'une photo. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class Lasting

/** Tout ce qui touche au téléphone. Les tests remplacent ce module d'un bloc. */
@Module
@InstallIn(SingletonComponent::class)
object CameraModule {
    @Provides
    @Singleton
    fun journal(@ApplicationContext context: Context): JournalStore = FileJournal(context).apply {
        note("App ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}")
    }

    /** Le moteur d'assemblage. Il charge du code C++ : les tests s'en passent. */
    @Provides
    @Singleton
    fun fusion() = Fusion()

    @Provides
    @Singleton
    fun exif(@ApplicationContext context: Context) =
        ExifWriter(Build.MANUFACTURER, Build.MODEL, "${context.applicationInfo.loadLabel(context.packageManager)} ${BuildConfig.VERSION_NAME}")

    @Provides
    @Singleton
    fun darkroom(fusion: Fusion, exif: ExifWriter, journal: JournalStore) = Darkroom(fusion, exif, journal)

    @Provides
    fun reprinter(darkroom: Darkroom): Reprinter = darkroom

    @Provides
    @Singleton
    fun engine(@ApplicationContext context: Context, fusion: Fusion, exif: ExifWriter, darkroom: Darkroom, journal: JournalStore): CameraEngine {
        val watchman = Watchman(BlazeFaceFinder(context), ZxingCodeFinder())
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        val trials = Trials(TrialPages(context, "${BuildConfig.VERSION_CODE} ${Build.FINGERPRINT}"), boot, journal)
        return Camera2Engine(
            context.getSystemService(CameraManager::class.java), watchman, Surveyor(fusion, watchman, journal), darkroom, exif, trials, journal,
        )
    }

    @Provides
    @Singleton
    fun settings(@ApplicationContext context: Context): SettingsStore = FileSettingsStore(context)

    @Provides
    @Singleton
    fun photos(@ApplicationContext context: Context): PhotoStore = MediaPhotoStore(context)

    @Provides
    @Singleton
    fun rolls(@ApplicationContext context: Context): RollStore = CacheRollStore(context)

    @Provides
    @Singleton
    fun backstage(@ApplicationContext context: Context): Backstage = SystemBackstage(context)

    @Provides
    @Singleton
    fun phone(@ApplicationContext context: Context): PhoneWatch = SystemPhoneWatch(context)

    @Provides
    fun motion(@ApplicationContext context: Context): MotionSource = SensorMotionSource(context)

    @Provides
    fun places(@ApplicationContext context: Context): PlaceSource = SystemPlaceSource(context)

    @Provides
    fun files(@ApplicationContext context: Context): SettingsFiles = ContentSettingsFiles(context)

    @Provides
    @Singleton
    fun crashReports(@ApplicationContext context: Context): CrashReports = AppCrashReports(context)

    @Provides
    @Singleton
    fun feedback(@ApplicationContext context: Context): Feedback = PhoneFeedback(context)

    @Provides
    fun clock(): Clock = SystemTime

    @Provides
    @Singleton
    @Lasting
    fun lasting(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
