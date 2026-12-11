package com.sentinel.recorder.storage

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class AnnotationAndQueryTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun appendCreateAndDeleteRoundTrip() {
        val baseDir = tempFolder.newFolder("storage")
        val writer = AnnotationWriter(baseDir)

        val zone = ZoneId.systemDefault()
        val dayTs = LocalDate.of(2026, 5, 10)
            .atTime(10, 30)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

        val createRecord = AnnotationRecord(
            action = "CREATE",
            group_id = "grp-001",
            category = "会议",
            title = "产品评审会",
            note = "讨论了 V2 时间线与标签归档方案",
            start_ts = dayTs,
            end_ts = dayTs + 30 * 60 * 1000L,
            chunk_ids = listOf("chunk-1", "chunk-2", "chunk-3"),
            created_at = dayTs + 31 * 60 * 1000L
        )
        val deleteRecord = AnnotationRecord(
            action = "DELETE",
            group_id = "grp-001",
            category = "会议",
            title = "产品评审会",
            note = "",
            start_ts = dayTs,
            end_ts = dayTs + 30 * 60 * 1000L,
            chunk_ids = listOf("chunk-1", "chunk-2", "chunk-3"),
            created_at = dayTs + 35 * 60 * 1000L
        )

        val createFile = writer.append(createRecord)
        val deleteFile = writer.append(deleteRecord)

        assertEquals(createFile.canonicalPath, deleteFile.canonicalPath)
        assertEquals("2026-05-10.jsonl", createFile.name)
        assertEquals("annotations", createFile.parentFile?.name)
        assertTrue(createFile.exists())

        val rawLines = createFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        assertEquals(2, rawLines.size)

        val parsed = writer.readRecords(createFile)
        assertEquals(listOf(createRecord, deleteRecord), parsed)
    }

    @Test
    fun dailyFileRoutingAcrossDates() {
        val baseDir = tempFolder.newFolder("storage_dates")
        val writer = AnnotationWriter(baseDir)
        val zone = ZoneId.systemDefault()

        val day1Ts = LocalDate.of(2026, 5, 10)
            .atTime(9, 0)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val day2Ts = LocalDate.of(2026, 5, 12)
            .atTime(14, 15)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

        val rec1 = AnnotationRecord(
            action = "CREATE",
            group_id = "grp-day1",
            category = "客户沟通",
            title = "客户需求回访",
            note = "确认交付周期",
            start_ts = day1Ts,
            end_ts = day1Ts + 60_000L,
            chunk_ids = listOf("c-10"),
            created_at = day1Ts + 70_000L
        )
        val rec2 = AnnotationRecord(
            action = "CREATE",
            group_id = "grp-day2",
            category = "灵感备忘",
            title = "离线检索优化",
            note = "按日期计数热力图",
            start_ts = day2Ts,
            end_ts = day2Ts + 120_000L,
            chunk_ids = listOf("c-20", "c-21"),
            created_at = day2Ts + 130_000L
        )

        val file1 = writer.append(rec1)
        val file2 = writer.append(rec2)

        assertEquals("2026-05-10.jsonl", file1.name)
        assertEquals("2026-05-12.jsonl", file2.name)
        assertNotEquals(file1.canonicalPath, file2.canonicalPath)

        val files = writer.listAnnotationFiles()
        assertEquals(listOf("2026-05-12.jsonl", "2026-05-10.jsonl"), files.map { it.name })
        assertEquals(listOf(rec1), writer.readRecords(file1))
        assertEquals(listOf(rec2), writer.readRecords(file2))
    }

    @Test
    fun emptyDirectoryAndMissingFileReturnEmpty() {
        val baseDir = tempFolder.newFolder("empty_storage")
        val writer = AnnotationWriter(baseDir)

        assertTrue(writer.listAnnotationFiles().isEmpty())
        assertTrue(writer.readRecords(File(baseDir, "annotations/2099-01-01.jsonl")).isEmpty())
    }

    @Test
    fun tagGroupEntityAndAnnotationRecordIntegrity() {
        val group = TagGroupEntity(
            id = "grp-xyz",
            category = "自定义",
            title = "架构复盘",
            startTs = 1_700_000_000_000L,
            endTs = 1_700_000_300_000L
        )
        assertEquals("", group.note)
        assertTrue(group.createdAt > 0L)

        val ref1 = TagGroupChunkCrossRef(groupId = group.id, chunkId = "chunk-a")
        val ref2 = TagGroupChunkCrossRef(groupId = group.id, chunkId = "chunk-a")
        assertEquals(ref1, ref2)

        val badge = ChunkTagBadge(
            chunkId = "chunk-a",
            groupId = group.id,
            category = group.category,
            title = group.title
        )
        assertEquals("自定义", badge.category)

        val dailyRow = DailyCountRow(dayKey = "2026-05-10", count = 7)
        assertEquals("2026-05-10", dailyRow.dayKey)
        assertEquals(7, dailyRow.count)

        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val record = AnnotationRecord(
            action = "CREATE",
            group_id = group.id,
            category = group.category,
            title = group.title,
            note = group.note,
            start_ts = group.startTs,
            end_ts = group.endTs,
            chunk_ids = listOf("chunk-a", "chunk-b"),
            created_at = group.createdAt
        )
        val encoded = json.encodeToString(AnnotationRecord.serializer(), record)
        val decoded = json.decodeFromString(AnnotationRecord.serializer(), encoded)
        assertEquals(record, decoded)
    }

    @Test
    fun readRecordsSkipsMalformedLinesAndSupportsConcurrentAppendAndRead() {
        val baseDir = tempFolder.newFolder("concurrent_annotations")
        val writer = AnnotationWriter(baseDir)
        val zone = ZoneId.systemDefault()
        val dayTs = LocalDate.of(2026, 6, 1)
            .atTime(12, 0)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

        val initial = AnnotationRecord(
            action = "CREATE",
            group_id = "grp-init",
            category = "会议",
            title = "初始化",
            note = "",
            start_ts = dayTs,
            end_ts = dayTs + 1000L,
            chunk_ids = listOf("c-0"),
            created_at = dayTs
        )
        val file = writer.append(initial)
        file.appendText("{corrupt_json_line\n", Charsets.UTF_8)

        val parsed = writer.readRecords(file)
        assertEquals(listOf(initial), parsed)

        val threads = (1..4).map { threadIdx ->
            Thread {
                for (i in 1..10) {
                    writer.append(
                        AnnotationRecord(
                            action = "CREATE",
                            group_id = "grp-$threadIdx-$i",
                            category = "灵感",
                            title = "并发记录",
                            note = "",
                            start_ts = dayTs + threadIdx * 1000L + i,
                            end_ts = dayTs + threadIdx * 1000L + i + 500L,
                            chunk_ids = listOf("c-$threadIdx-$i"),
                            created_at = dayTs
                        )
                    )
                    writer.readRecords(file)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        val finalRecords = writer.readRecords(file)
        assertEquals(41, finalRecords.size)
        assertEquals("sentinel_recorder.db", AppDatabase.DATABASE_NAME)
    }
}
