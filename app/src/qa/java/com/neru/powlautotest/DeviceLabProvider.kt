package com.neru.powlautotest

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor

/** Only in QA. An already-authorized ADB shell may read the existing bundle. */
class DeviceLabProvider : ContentProvider() {
 override fun onCreate()=true
 override fun getType(uri:Uri)="application/zip"
 override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
  check(Binder.getCallingUid()==2000){"Only authorized ADB shell may export QA diagnostics"}
  require(mode=="r" && uri.path=="/diagnostics" && uri.query==null){"Read-only diagnostics endpoint"}
  val ctx=checkNotNull(context)
  check(ctx.packageName=="com.neru.powlautotest.qa")
  return ParcelFileDescriptor.open(DiagnosticBundleExporter.create(ctx),ParcelFileDescriptor.MODE_READ_ONLY)
 }
 override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
 override fun insert(uri:Uri,values:ContentValues?):Uri?=throw UnsupportedOperationException()
 override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException()
 override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException()
}
