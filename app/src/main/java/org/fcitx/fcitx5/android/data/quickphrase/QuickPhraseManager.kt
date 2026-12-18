/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.quickphrase

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.errorRuntime
import org.fcitx.fcitx5.android.utils.withTempDir
import timber.log.Timber
import java.io.File
import java.io.InputStream

object QuickPhraseManager {

    private val builtinQuickPhraseDir = File(
        DataManager.dataDir, "usr/share/fcitx5/data/quickphrase.d"
    )

    // 外部存储可能在 Direct Boot / 开机阶段尚未挂载，此时降级到内部存储，
    // 避免 getExternalFilesDir(null)!! 抛异常导致启动失败。
    private val customQuickPhraseDir: File
        get() {
            val base = runCatching { appContext.getExternalFilesDir(null) }.getOrNull()
                ?: appContext.filesDir
            return File(base, "data/data/quickphrase.d").also { it.mkdirs() }
        }

    /**
     * 清空“快速输入编辑器”的全部内容：
     * - 内置 quickphrase.d 文件（由 DataManager 同步到 dataDir）
     * - 用户自定义 quickphrase.d 文件及其覆盖/禁用文件
     * - 旧的单个 QuickPhrase.mb 数据文件（若存在）
     */
    fun clearAll() {
        runCatching {
            builtinQuickPhraseDir.listFiles()?.forEach { it.deleteRecursively() }
        }.onFailure {
            Timber.w(it, "QuickPhraseManager.clearAll: failed to clear builtin quickphrase")
        }
        runCatching {
            customQuickPhraseDir.listFiles()?.forEach { it.deleteRecursively() }
        }.onFailure {
            Timber.w(it, "QuickPhraseManager.clearAll: failed to clear custom quickphrase")
        }
        runCatching {
            File(DataManager.dataDir, "usr/share/fcitx5/data/QuickPhrase.mb").delete()
            customQuickPhraseDir.parentFile?.resolve("QuickPhrase.mb")?.delete()
        }.onFailure {
            Timber.w(it, "QuickPhraseManager.clearAll: failed to clear legacy QuickPhrase.mb")
        }
    }

    fun listQuickPhrase(): List<QuickPhrase> {
        val builtin = listDir(builtinQuickPhraseDir) { file ->
            BuiltinQuickPhrase(file, File(customQuickPhraseDir, file.name))
        }
        val custom = listDir(customQuickPhraseDir) { file ->
            CustomQuickPhrase(file).takeUnless { cq -> builtin.any { cq.name == it.name } }
        }
        return builtin + custom
    }

    fun newEmpty(name: String): CustomQuickPhrase {
        val file = File(customQuickPhraseDir, "$name.${QuickPhrase.EXT}")
        file.createNewFile()
        return CustomQuickPhrase(file)
    }

    private fun importFromFile(file: File): Result<CustomQuickPhrase> {
        return runCatching {
            // check quickphrase format of each line
            file.readLines().forEachIndexed { idx, line ->
                if (line.isNotBlank() && QuickPhraseEntry.fromLine(line) == null) {
                    errorRuntime(R.string.exception_quickphrase_parse, "\n(${idx + 1}) $line")
                }
            }
            val dest = File(customQuickPhraseDir, file.name)
            file.copyTo(dest)
            CustomQuickPhrase(dest)
        }
    }

    fun importFromInputStream(stream: InputStream, fileName: String): Result<CustomQuickPhrase> {
        return stream.use { i ->
            withTempDir { dir ->
                val tempFile = dir.resolve(fileName)
                tempFile.outputStream().use { o -> i.copyTo(o) }
                importFromFile(tempFile)
            }
        }
    }

    private fun <T : QuickPhrase> listDir(
        dir: File,
        block: (File) -> T?
    ): List<T> =
        dir.listFiles()
            ?.mapNotNull { file ->
                file.name.takeIf { name ->
                    name.endsWith(".${QuickPhrase.EXT}") || name.endsWith(".${QuickPhrase.EXT}.${QuickPhrase.DISABLE}")
                }
                    ?.let { block(file) }
            } ?: listOf()


}