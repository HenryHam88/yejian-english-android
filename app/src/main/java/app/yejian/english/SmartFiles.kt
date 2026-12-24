package app.yejian.english

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import app.yejian.english.domain.importer.*
import java.io.*
import java.security.MessageDigest
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper

internal class SmartFiles(val ctx:Context,folder:String="smart-sources") {
    val dir=File(ctx.filesDir,folder).apply { mkdirs() }
    val resolver=ctx.contentResolver
    fun file(key:String):File {
        require(key.matches(Regex("[a-f0-9]{64}")))
        return File(dir,key)
    }
    fun children(tree:Uri):List<Uri>{
        val found=mutableListOf<Uri>()
        val visited=mutableSetOf<String>()
        fun walk(id:String,depth:Int){
            if(!visited.add(id) || depth>12)return
            val u=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id)
            val c=DocumentsContract.Document.MIME_TYPE_DIR
            resolver.query(u,arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_DISPLAY_NAME),null,null,null)?.use {
                while(it.moveToNext()){
                    val key=it.getString(0)
                    if(it.getString(1)==c)walk(key,depth+1)
                    else if(it.getString(2).orEmpty().substringAfterLast('.').lowercase() in
                        listOf("png","jpeg","jpg","webp","heic","bmp","pdf","docx","txt","md"))
                        found.add(DocumentsContract.buildDocumentUriUsingTree(tree,key))
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(tree),0)
        return found
    }
    fun copy(uri:Uri):String {
        val tmp=File.createTempFile("smart",".tmp",dir)
        try{
            val hash=MessageDigest.getInstance("SHA-256")
            resolver.openInputStream(uri)!!.use { src->
                tmp.outputStream().buffered().use { dest->
                    val buf=ByteArray(65536)
                    var size=0L
                    while(true){
                        val n=src.read(buf)
                        if(n<0)break
                        if(size%(1024*1024)==0L)check(dir.usableSpace>32L*1024*1024){"存储不足，请先释放空间"}
                        size+=n;dest.write(buf,0,n);hash.update(buf,0,n)
                    }
                    check(size>0){"文件为空"}
                }
            }
            val key=hash.digest().joinToString(""){"%02x".format(it)}
            val dest=file(key)
            if(!dest.exists())check(tmp.renameTo(dest)){"文件保存失败"}
            return key
        } finally {tmp.delete()}
    }
    fun pages(key:String,name:String,uri:Uri):List<SmartPage>{
        val f=file(key)
        val ext=name.substringAfterLast('.').lowercase()
        val type=resolver.getType(uri).orEmpty()
        val time=runCatching {resolver.query(uri,arrayOf("last_modified"),null,null,null)?.use {
            if(it.moveToFirst() && it.columnCount>0)it.getLong(0) else 0L }}.getOrNull() ?: 0L
        fun text(t:String):List<SmartPage>{
            require(t.isNotBlank()){"正文为空"}
            return listOf(SmartPage(key,name,1,t,stamp=time))
        }
        return when {
            type.startsWith("image/") || ext in listOf("png","jpeg","jpg","heic","bmp","webp")->{
                val o=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                BitmapFactory.decodeFile(f.path,o)
                require(o.outWidth>0){"图片无法解码"}
                val rotated=runCatching { when(android.media.ExifInterface(f.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1)){6->90;3->180;8->270;else->0} }.getOrDefault(0)
                val taken=runCatching {
                    val date=android.media.ExifInterface(f.path).getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)
                    date?.let {java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss",java.util.Locale.US).parse(it)?.time}
                }.getOrNull()
                listOf(SmartPage(key,name,1,scan=true,image=true,stamp=taken ?: time,rotation=rotated,
                    warning=if(o.outWidth>o.outHeight && rotated==0)"横向图片，请核对方向" else ""))
            }
            ext=="pdf" || type=="application/pdf"->{
                PDFBoxResourceLoader.init(ctx)
                PDDocument.load(f).use { doc->
                    val stripper=PDFTextStripper().apply { sortByPosition=false }
                    val rawPages=(1..doc.numberOfPages).map { n->
                        stripper.startPage=n;stripper.endPage=n
                        val t=stripper.getText(doc).trim()
                        val images=runCatching {
                            doc.getPage(n-1).resources?.let { res->res.xObjectNames.any {res.isImageXObject(it)} }
                        }.getOrNull()==true
                        val kind=SourcePage(n,t,imageAvailable=images).kind
                        Triple(n, t, images to kind)
                    }
                    val mostlyDigital=rawPages.count { it.third.second==PageKind.TEXT } >= 2
                    rawPages.map { (n, t, meta) ->
                        val (images, kind)=meta
                        val needsOcr=kind==PageKind.SCANNED || (kind==PageKind.MIXED && images && !mostlyDigital)
                        SmartPage(key,name,n,t,scan=needsOcr || images,selected=needsOcr,stamp=time,
                            warning=if(kind==PageKind.MIXED && !mostlyDigital)"文字较少，可选择保留文字层" else if(images && kind==PageKind.TEXT)"含图片，默认读取文字层，若有遗漏可在校对中启用 OCR" else "")
                    }
                }
            }
            ext=="docx"->{
                require(f.length()<64L*1024*1024){"Word 文件过大，请拆分"}
                val doc=DocxParser.parse(f.readBytes(),name) as? DocParseResult.Ok ?: error("请检查 Word 文件")
                text(DocxParser.toParagraphs(doc.blocks).joinToString("\n\n"))
            }
            type.startsWith("text/") || ext in listOf("txt","md")->{
                require(f.length()<=12L*1024*1024){"请拆分文本"}
                text(f.readText())
            }
            else->error("请使用图片、PDF、DOCX、TXT 或 Markdown")
        }
    }
    fun bitmap(p:SmartPage,limit:Int):Bitmap {
        val f=file(p.file)
        val raw=if(p.image){
            val o=BitmapFactory.Options().apply {inJustDecodeBounds=true}
            BitmapFactory.decodeFile(f.path,o)
            o.inJustDecodeBounds=false
            o.inSampleSize=1
            while(maxOf(o.outWidth,o.outHeight)/o.inSampleSize>limit)o.inSampleSize*=2
            requireNotNull(BitmapFactory.decodeFile(f.path,o))
        } else ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY).use {fd->
            PdfRenderer(fd).use { pdf->pdf.openPage(p.number-1).use {pg->
                val factor=minOf(2f,limit.toFloat()/maxOf(pg.width,pg.height))
                Bitmap.createBitmap((pg.width*factor).toInt().coerceAtLeast(1),(pg.height*factor).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE);pg.render(it,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }}
        }
        val cut=raw.height*p.crop.coerceIn(0,20)/100
        val dst=Bitmap.createBitmap(raw,0,cut,raw.width,raw.height-2*cut,Matrix().apply {postRotate(p.rotation.toFloat())},true)
        if(dst!==raw)raw.recycle()
        return dst
    }
    fun png(p:SmartPage):ByteArray {
        if(p.image && p.crop==0 && p.rotation==0){
            val f=file(p.file)
            if(f.length() in 1..(4L*1024*1024)){
                val b=f.readBytes()
                if(b.size>=8 && b[0]==0x89.toByte() && b[1]==0x50.toByte() && b[2]==0x4E.toByte() && b[3]==0x47.toByte()) return b
            }
        }
        val bmp=bitmap(p,2200)
        try{return ByteArrayOutputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG,100,it));it.toByteArray() }}
        finally {bmp.recycle()}
    }
}
