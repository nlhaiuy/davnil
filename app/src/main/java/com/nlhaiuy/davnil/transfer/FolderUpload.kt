package com.nlhaiuy.davnil.transfer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.nlhaiuy.davnil.data.WebDavClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext

private const val MAX_FILES = 500
private const val MAX_FOLDERS = 200

/** 手机上的一个文件夹；files 是直接放在里面的文件。 */
private class LocalFolder(val path: List<String>, val files: MutableList<LocalFile> = mutableListOf())

/**
 * 把整个文件夹加入上传队列，保留目录结构。
 * 云端已有同名文件夹时另起新名，不会混进去。返回文件数。
 */
suspend fun uploadFolder(
    context: Context,
    client: WebDavClient,
    transfers: Transfers,
    tree: Uri,
    directory: String,
): Int {
    // 授权覆盖文件夹内的全部文件，应用重启后仍可继续上传
    context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val (name, folders) = withContext(Dispatchers.IO) { scan(context, tree) }

    val taken = client.list(directory).map { it.name }.toSet()
    val rootName = generateSequence(0) { it + 1 }
        .map { if (it == 0) name else "$name ($it)" }
        .first { it !in taken }
    val remote = HashMap<List<String>, String>()
    // 扫描是按层进行的，父文件夹总在前面
    for (folder in folders) {
        val parent = if (folder.path.isEmpty()) directory else remote.getValue(folder.path.dropLast(1))
        val own = folder.path.lastOrNull() ?: rootName
        client.createFolder(parent, own)
        remote[folder.path] = client.child(parent, own, directory = true).toString()
    }
    for (folder in folders) {
        if (folder.files.isNotEmpty()) transfers.uploadListed(folder.files, remote.getValue(folder.path))
    }
    return folders.sumOf { it.files.size }
}

private suspend fun scan(context: Context, tree: Uri): Pair<String, List<LocalFolder>> {
    val resolver = context.contentResolver
    val rootId = DocumentsContract.getTreeDocumentId(tree)
    val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
    val name = resolver.query(root, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
        ?: throw IOException("无法读取这个文件夹")

    val folders = mutableListOf(LocalFolder(emptyList()))
    val ids = mutableListOf(rootId)
    var files = 0
    var index = 0
    while (index < folders.size) {
        coroutineContext.ensureActive()
        val folder = folders[index]
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, ids[index])
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE,
        )
        val cursor = resolver.query(children, columns, null, null, null)
            ?: throw IOException("无法读取这个文件夹")
        cursor.use {
            while (it.moveToNext()) {
                val id = it.getString(0)
                val child = it.getString(1) ?: continue
                // 隐藏文件多是缩略图缓存之类
                if (child.startsWith(".")) continue
                if (it.getString(2) == Document.MIME_TYPE_DIR) {
                    folders.add(LocalFolder(folder.path + child))
                    ids.add(id)
                } else {
                    val size = if (it.isNull(3)) -1L else it.getLong(3)
                    folder.files.add(LocalFile(DocumentsContract.buildDocumentUriUsingTree(tree, id), child, size))
                    files++
                }
            }
        }
        // 超出时整个不传，避免只传了一部分却不知道
        if (files > MAX_FILES || folders.size > MAX_FOLDERS) {
            throw IOException("文件夹太大（超过 $MAX_FILES 个文件或 $MAX_FOLDERS 个子文件夹），请分批上传")
        }
        index++
    }
    return name to folders
}
