package com.aistudio.localizador.ui

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import com.aistudio.localizador.data.model.Route
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.model.Waypoint
import com.aistudio.localizador.data.repository.RouteRepository
import com.aistudio.localizador.domain.usecase.PurgeOrphanPhotosUseCase
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class BackupUseCaseTest {

    private lateinit var tempDir: File
    private lateinit var filesDir: File
    private lateinit var cacheDir: File
    private lateinit var imageDir: File

    private val context: Context = mockk(relaxed = true)
    private val contentResolver: ContentResolver = mockk(relaxed = true)
    private val repository: RouteRepository = mockk(relaxed = true)
    private val geocoderUseCase: GeocoderUseCase = mockk(relaxed = true)
    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var purgeOrphanPhotosUseCase: PurgeOrphanPhotosUseCase
    private lateinit var backupUseCase: BackupUseCase

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic(Log::class)
        mockkStatic(Toast::class)
        mockkStatic(FileProvider::class)

        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>(), any()) } returns 0
        every { Toast.makeText(any(), any<CharSequence>(), any()) } returns mockk(relaxed = true)
        every { FileProvider.getUriForFile(any(), any(), any()) } answers {
            val file = thirdArg<File>()
            mockk<Uri>(relaxed = true) {
                every { this@mockk.toString() } returns "content://com.aistudio.localizador.fileprovider/files/images/${file.name}"
            }
        }

        tempDir = kotlin.io.path.createTempDirectory("backup_test").toFile()
        filesDir = File(tempDir, "files").apply { mkdirs() }
        cacheDir = File(tempDir, "cache").apply { mkdirs() }
        imageDir = File(filesDir, "images").apply { mkdirs() }

        every { context.filesDir } returns filesDir
        every { context.cacheDir } returns cacheDir
        every { context.packageName } returns "com.aistudio.localizador"
        every { context.contentResolver } returns contentResolver

        coEvery { geocoderUseCase.fetchLocationDetails(any(), any()) } returns Triple("Dirección", "País", "Ciudad")

        purgeOrphanPhotosUseCase = PurgeOrphanPhotosUseCase(context, repository)
        backupUseCase = BackupUseCase(context, repository, geocoderUseCase, purgeOrphanPhotosUseCase)
    }

    @After
    fun tearDown() {
        unmockkStatic(FileProvider::class)
        unmockkStatic(Toast::class)
        unmockkStatic(Log::class)
        Dispatchers.resetMain()
        clearAllMocks()
        tempDir.deleteRecursively()
    }

    private fun readZipEntries(zipFile: File): Set<String> {
        val entries = mutableSetOf<String>()
        ZipInputStream(zipFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries.add(entry.name)
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return entries
    }

    @Test
    fun `prepareBackup_only_packages_referenced_images_and_purges_orphans`() = runTest {
        File(imageDir, "IMG_DIA13.jpg").writeText("old13")
        File(imageDir, "IMG_DIA14.jpg").writeText("old14")
        File(imageDir, "IMG_DIA15.jpg").writeText("keep15")

        val fav15 = SavedLocation(
            id = 1,
            name = "Punto Día 15",
            address = "Calle 15",
            latitude = -34.60,
            longitude = -58.38,
            photoPath = "content://com.aistudio.localizador.fileprovider/files/images/IMG_DIA15.jpg"
        )
        every { repository.allSavedLocations } returns flowOf(listOf(fav15))
        every { repository.allRoutes } returns flowOf(emptyList())
        coEvery { repository.getAllReferencedPhotoPaths() } returns listOf(fav15.photoPath!!)

        val zipFile = backupUseCase.prepareBackup()

        assertNotNull(zipFile)
        val entries = readZipEntries(zipFile!!)
        assertTrue(entries.contains("favoritos.txt"))
        assertTrue(entries.contains("images/IMG_DIA15.jpg"))
        assertFalse(entries.contains("images/IMG_DIA13.jpg"))
        assertFalse(entries.contains("images/IMG_DIA14.jpg"))
        assertTrue(File(imageDir, "IMG_DIA15.jpg").exists())
        assertFalse(File(imageDir, "IMG_DIA13.jpg").exists())
        assertFalse(File(imageDir, "IMG_DIA14.jpg").exists())
    }

    @Test
    fun `prepareBackup_day16_after_deleting_day15_excludes_day15_images`() = runTest {
        File(imageDir, "IMG_DIA15.jpg").writeText("deleted15")
        File(imageDir, "IMG_DIA16.jpg").writeText("keep16")

        val fav16 = SavedLocation(
            id = 2,
            name = "Punto Día 16",
            address = "Calle 16",
            latitude = -34.61,
            longitude = -58.39,
            photoPath = "content://com.aistudio.localizador.fileprovider/files/images/IMG_DIA16.jpg"
        )
        every { repository.allSavedLocations } returns flowOf(listOf(fav16))
        every { repository.allRoutes } returns flowOf(emptyList())
        coEvery { repository.getAllReferencedPhotoPaths() } returns listOf(fav16.photoPath!!)

        val zipFile = backupUseCase.prepareBackup()

        assertNotNull(zipFile)
        val entries = readZipEntries(zipFile!!)
        assertTrue(entries.contains("images/IMG_DIA16.jpg"))
        assertFalse(entries.contains("images/IMG_DIA15.jpg"))
        assertTrue(File(imageDir, "IMG_DIA16.jpg").exists())
        assertFalse(File(imageDir, "IMG_DIA15.jpg").exists())
    }

    @Test
    fun `prepareBackup_with_no_referenced_images_creates_zip_without_images`() = runTest {
        File(imageDir, "IMG_HUERFANA_1.jpg").writeText("orphan1")
        File(imageDir, "IMG_HUERFANA_2.png").writeText("orphan2")

        val route = Route(id = 5, name = "Ruta sin fotos", startTime = 1000L, endTime = 2000L, distanceMeters = 100.0)
        val wpNoPhoto = Waypoint(id = 1, routeId = 5, name = "WP", description = "", latitude = -34.6, longitude = -58.3, photoPath = null)

        every { repository.allSavedLocations } returns flowOf(emptyList())
        every { repository.allRoutes } returns flowOf(listOf(route))
        coEvery { repository.getLocationPointsSync(5) } returns emptyList()
        coEvery { repository.getWaypointsSync(5) } returns listOf(wpNoPhoto)
        coEvery { repository.getAllReferencedPhotoPaths() } returns emptyList()

        val zipFile = backupUseCase.prepareBackup()

        assertNotNull(zipFile)
        val entries = readZipEntries(zipFile!!)
        assertTrue(entries.contains("rutas.txt"))
        assertTrue(entries.contains("marcadores.txt"))
        assertTrue(entries.none { it.startsWith("images/") })
        assertFalse(File(imageDir, "IMG_HUERFANA_1.jpg").exists())
        assertFalse(File(imageDir, "IMG_HUERFANA_2.png").exists())
    }

    @Test
    fun `restoreFromZip_links_extracted_photos_and_purges_orphan_zip_images`() = runTest {
        val zipBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("favoritos.txt"))
                zos.write("Fav Valido|Av. Siempre Viva|-34.60|-58.38|Nota|Autor|content://old/files/images/IMG_VALIDA.jpg|123|a@b.com|false|#FFD700|AR|BA|1700000000".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("rutas.txt"))
                zos.write("1|Ruta Restaurada|1000|2000|250.0|5.0|3.0".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("marcadores.txt"))
                zos.write("1|WP Foto|Desc|-34.61|-58.39|content://old/files/images/IMG_WP.jpg|Autor|#00FF00".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("images/IMG_VALIDA.jpg"))
                zos.write("img_valida".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("images/IMG_WP.jpg"))
                zos.write("img_wp".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("images/IMG_HUERFANA_VIEJA.jpg"))
                zos.write("img_orphan".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

        val uri = mockk<Uri>(relaxed = true)
        every { contentResolver.openInputStream(uri) } returns ByteArrayInputStream(zipBytes)
        coEvery { repository.insertRouteDirectly(any()) } returns 10
        coEvery { repository.insertIfNew(any()) } returns 1L
        coEvery { repository.getAllReferencedPhotoPaths() } returns listOf(
            "content://com.aistudio.localizador.fileprovider/files/images/IMG_VALIDA.jpg",
            "content://com.aistudio.localizador.fileprovider/files/images/IMG_WP.jpg"
        )

        val result = backupUseCase.restoreFromZip(uri)

        assertTrue(result)

        val favSlot = slot<SavedLocation>()
        coVerify { repository.insertIfNew(capture(favSlot)) }
        assertEquals(
            "content://com.aistudio.localizador.fileprovider/files/images/IMG_VALIDA.jpg",
            favSlot.captured.photoPath
        )

        coVerify {
            repository.addWaypoint(
                routeId = 10,
                name = "WP Foto",
                description = "Desc",
                latitude = -34.61,
                longitude = -58.39,
                photoPath = "content://com.aistudio.localizador.fileprovider/files/images/IMG_WP.jpg",
                author = "Autor",
                color = "#00FF00"
            )
        }

        assertTrue(File(imageDir, "IMG_VALIDA.jpg").exists())
        assertTrue(File(imageDir, "IMG_WP.jpg").exists())
        assertFalse(File(imageDir, "IMG_HUERFANA_VIEJA.jpg").exists())
    }
}
