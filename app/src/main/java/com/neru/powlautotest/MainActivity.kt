package com.neru.powlautotest
import android.content.*
import android.os.*
import android.provider.Settings
import android.widget.*
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
class MainActivity:AppCompatActivity(){
 private val h=Handler(Looper.getMainLooper())
 private lateinit var results:TextView
 private lateinit var state:TextView
 private lateinit var collectionOverview:TextView
 private lateinit var homeExperimentInfo:TextView
 private var lastShown=""
 private fun TextView.setTextIfChanged(value:String){
  if(text.toString()!=value) text=value
 }
 private val refresh=object:Runnable{override fun run(){
  val s=PowlAccessibilityService.instance
  state.setTextIfChanged(if(s==null)"アクセシビリティ：未接続" else "アクセシビリティ：接続済み")
  collectionOverview.setTextIfChanged(CollectionRunStore.summary(this@MainActivity))
  findViewById<TextView>(R.id.visualDiagnosticsCount).setTextIfChanged(
   "保存画像：${ScreenshotDiagnostics.count(this@MainActivity)}枚（最大${ScreenshotDiagnostics.MAX_SAVED_IMAGES}枚）")
  val preferred=HomeTouchProfile.bestTrialId(this@MainActivity)
  val style=HomeTouchTrials.variants.firstOrNull{it.id==preferred}
  val latest=HomeTrialJournal.shortSummary(this@MainActivity)
  homeExperimentInfo.setTextIfChanged(latest + "\n" +
   HomeManualComparison.summary(this@MainActivity) + "\n" +
   HomeRecoveryJournal.summary(this@MainActivity) +
   if(style!=null && !latest.contains("HOME成功")) "\n以前に成功を記録した入力：${style.label}" else "")
  val text=s?.report.orEmpty()
  if(text.isNotBlank() && text!=lastShown){lastShown=text;results.text=text}
  h.postDelayed(this,500)
 }}
 private val drivePicker=registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()){result->
  val data=result.data
  val uri=data?.data
  if(result.resultCode==RESULT_OK && uri!=null){
   try{DriveDiagnosticTarget.select(this,uri,data?.flags?:0);sendDriveDiagnostics()}
   catch(e:Exception){Toast.makeText(this,e.message?:"Drive保存先を設定できません",Toast.LENGTH_LONG).show()}
  }
 }
 private fun pickDriveTarget(){
  AlertDialog.Builder(this).setTitle("初回：Driveの診断保存先を指定")
   .setMessage("左メニューからGoogle Driveを選び、このチャットと連携したGoogleアカウントの「Torima Diagnostics」フォルダへ保存してください。以後は同じ診断ファイルを更新します。地図などを含む診断画像が送信されます。")
   .setPositiveButton("保存先を選ぶ"){_,_->
    drivePicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
     addCategory(Intent.CATEGORY_OPENABLE);type="application/zip"
     putExtra(Intent.EXTRA_TITLE,DriveDiagnosticTarget.FILE_NAME)
     addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    })
   }.setNegativeButton("キャンセル",null).show()
 }
 private var driveSending=false
 private fun sendDriveDiagnostics(){
  if(PowlAccessibilityService.instance?.isManualRecordingBusy()==true){
   Toast.makeText(this,"操作バーの「手動記録を保存」が終わってから送信してください",Toast.LENGTH_LONG).show();return
  }
  if(driveSending)return
  if(DriveDiagnosticTarget.target(this)==null){pickDriveTarget();return}
  driveSending=true
  val button=findViewById<Button>(R.id.sendDriveDiagnostics);button.isEnabled=false
  Toast.makeText(this,"最新診断を作成してDriveへ送信中",Toast.LENGTH_SHORT).show()
  Thread{
   val message=try{DriveDiagnosticTarget.send(this,DiagnosticBundleExporter.create(this))}
    catch(e:Exception){"Drive送信失敗：${e.message?:e.javaClass.simpleName}。保存先を確認・再設定してください"}
   runOnUiThread{driveSending=false;button.isEnabled=true
    findViewById<TextView>(R.id.driveDiagnosticStatus).text=message
    Toast.makeText(this,message,Toast.LENGTH_LONG).show()
   }
  }.start()
 }
 private fun section(toggleId:Int,panelId:Int){
  val button=findViewById<Button>(toggleId)
  val panel=findViewById<View>(panelId)
  val title=button.text.toString()
  fun display(open:Boolean){
   panel.visibility=if(open)View.VISIBLE else View.GONE
   button.text=(if(open)"▴ " else "▾ ")+title
  }
  display(false)
  button.setOnClickListener{display(panel.visibility!=View.VISIBLE)}
 }
 override fun onCreate(b:Bundle?){super.onCreate(b);setContentView(R.layout.activity_main)
  section(R.id.sharingToggle,R.id.sharingPanel)
  section(R.id.settingsToggle,R.id.settingsPanel)
  section(R.id.learningToggle,R.id.learningPanel)
  section(R.id.advancedToggle,R.id.advancedPanel)
  findViewById<Button>(R.id.sendDriveDiagnostics).setOnClickListener{sendDriveDiagnostics()}
  findViewById<Button>(R.id.changeDriveDiagnosticTarget).setOnClickListener{pickDriveTarget()}

  results=findViewById(R.id.results);state=findViewById(R.id.debugStatus)
  collectionOverview=findViewById(R.id.collectionOverview)
  homeExperimentInfo=findViewById(R.id.homeExperimentInfo)
  collectionOverview.text=CollectionRunStore.summary(this)
  findViewById<Button>(R.id.checkUpdate).setOnClickListener{ TorimaUpdater(this,findViewById(R.id.updateStatus)).check() }
  findViewById<Switch>(R.id.fastAdMode).apply{
   isChecked=FastAdMode.enabled(this@MainActivity)
   setOnCheckedChangeListener{_,checked->
    FastAdMode.setEnabled(this@MainActivity,checked)
    Toast.makeText(this@MainActivity,
     if(checked)"高速実験ON：広告終了後の固定保護を無効にしました"
     else "通常モード：広告後4秒保護を有効にしました",
     Toast.LENGTH_LONG).show()
   }
  }
  findViewById<Switch>(R.id.enableHomeRecovery).apply{
   isChecked=HomeRecoveryPolicy.enabled(this@MainActivity)
   setOnCheckedChangeListener{_,checked->
    HomeRecoveryPolicy.setEnabled(this@MainActivity,checked)
    Toast.makeText(this@MainActivity,
     if(checked)"HOMEの自動復旧を有効にしました" else "HOMEの自動復旧を無効にしました",
     Toast.LENGTH_SHORT).show()
   }
  }
  findViewById<Button>(R.id.openSettings).setOnClickListener{startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}
  findViewById<Button>(R.id.shareAllDiagnostics).setOnClickListener{
   if(PowlAccessibilityService.instance?.isManualRecordingBusy()==true){
    Toast.makeText(this,"操作バーの「手動記録を保存」が終わってから共有してください",Toast.LENGTH_LONG).show()
    return@setOnClickListener
   }
   // Freeze the journal so the report and images describe the same trial run.
   PowlAccessibilityService.instance?.let{
    if(it.isAutomaticOperationRunning())it.stopAutomaticOperation()
    if(it.isManualHomeComparisonRunning())it.finishManualHomeComparison()
   }
   Toast.makeText(this,"HOME結果・操作履歴・画像をZIPにまとめています",Toast.LENGTH_SHORT).show()
   Thread{
    try{
     val zip=DiagnosticBundleExporter.create(this)
     runOnUiThread{
      try{
       val uri=FileProvider.getUriForFile(this,"$packageName.fileprovider",zip)
       val share=Intent(Intent.ACTION_SEND).apply{
        type="application/zip"
        putExtra(Intent.EXTRA_STREAM,uri)
        clipData=ClipData.newUri(contentResolver,"Torima 診断ZIP",uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
       }
       startActivity(Intent.createChooser(share,"ChatGPTなどへ診断ZIPを1つ共有"))
      }catch(e:Exception){
       Toast.makeText(this,"共有画面を開けません：${e.javaClass.simpleName}",Toast.LENGTH_LONG).show()
      }
     }
    }catch(e:Exception){
     runOnUiThread{Toast.makeText(this,
      "診断ZIP作成に失敗：${e.javaClass.simpleName}",Toast.LENGTH_LONG).show()}
    }
   }.start()
  }
  findViewById<Button>(R.id.checkHome).setOnClickListener{runTest(false)}
  findViewById<Button>(R.id.tapHome).setOnClickListener{runTest(true)}

  findViewById<Button>(R.id.startCollector).setOnClickListener{
   val service=PowlAccessibilityService.instance
   val message=service?.showScreenCollector() ?:"アクセシビリティが未接続です。先に有効にしてください。"
   if(service!=null && !message.startsWith("記録バーを表示できません")){
    val torima=packageManager.getLaunchIntentForPackage("jp.co.incrementp.milemobile")
    if(torima!=null)runCatching{startActivity(torima)}
   }
   Toast.makeText(this,message,Toast.LENGTH_LONG).show()
  }
  findViewById<Button>(R.id.stopCollector).setOnClickListener{
   val message=PowlAccessibilityService.instance?.hideScreenCollector() ?: "記録バーは表示されていません"
   Toast.makeText(this,message,Toast.LENGTH_LONG).show()
  }
  findViewById<Button>(R.id.copyCollector).setOnClickListener{
   val data=ScreenCollector.export(this)
   (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
    .setPrimaryClip(ClipData.newPlainText("Torima screen samples",data))
   Toast.makeText(this,"${ScreenCollector.count(this)}画面分のログをコピーしました（${data.length}文字）",Toast.LENGTH_LONG).show()
  }
  findViewById<Button>(R.id.shareVisualDiagnostics).setOnClickListener{
   if(ScreenshotDiagnostics.count(this)==0){
    Toast.makeText(this,"画像記録がありません。トリマの操作バーで「画像」を押してください",Toast.LENGTH_LONG).show()
   }else{
    Toast.makeText(this,"画像のZIPを準備中…",Toast.LENGTH_SHORT).show()
    Thread{
     try{
      val zip=ScreenshotDiagnostics.createShareZip(this)
      runOnUiThread{
       if(zip==null){
        Toast.makeText(this,"画像記録がありません",Toast.LENGTH_LONG).show()
       }else{
        val uri=FileProvider.getUriForFile(this,"$packageName.fileprovider",zip)
        val intent=Intent(Intent.ACTION_SEND).apply{
         type="application/zip"
         putExtra(Intent.EXTRA_STREAM,uri)
         addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent,"Torima画像診断を共有"))
       }
      }
     }catch(e:Exception){
      runOnUiThread{Toast.makeText(this,
       "ZIP共有に失敗：${e.javaClass.simpleName}",Toast.LENGTH_LONG).show()}
     }
    }.start()
   }
  }
  findViewById<Button>(R.id.copyVisualDiagnostics).setOnClickListener{
   val data=ScreenshotDiagnostics.exportInfo(this)
   (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
    .setPrimaryClip(ClipData.newPlainText("Torima 画像診断の候補",data))
   Toast.makeText(this,"候補座標をコピーしました（画像本体はZIP共有）",Toast.LENGTH_LONG).show()
  }
  findViewById<Button>(R.id.clearVisualDiagnostics).setOnClickListener{
   AlertDialog.Builder(this)
    .setTitle("画像診断を削除しますか？")
    .setMessage("保存した画像と候補座標の記録が消えます。共有済みのZIPは削除されません。")
    .setNegativeButton("キャンセル",null)
    .setPositiveButton("削除"){_,_->
     ScreenshotDiagnostics.clear(this)
     findViewById<TextView>(R.id.visualDiagnosticsCount).text="保存画像：0枚"
     Toast.makeText(this,"画像診断を削除しました",Toast.LENGTH_SHORT).show()
    }.show()
  }
  findViewById<Button>(R.id.clearCollector).setOnClickListener{
   AlertDialog.Builder(this)
    .setTitle("収集ログを全件削除しますか？")
    .setMessage("コピー前に削除すると元に戻せません。")
    .setNegativeButton("キャンセル",null)
    .setPositiveButton("削除"){_,_->
     ScreenCollector.clear(this)
     Toast.makeText(this,"収集ログを削除しました",Toast.LENGTH_SHORT).show()
    }.show()
  }

  findViewById<Button>(R.id.copyCollectionHistory).setOnClickListener{
   val data=CollectionRunStore.export(this)
   (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
    .setPrimaryClip(ClipData.newPlainText("Torima 回収タスク履歴",data))
   Toast.makeText(this,"回収履歴をコピーしました",Toast.LENGTH_LONG).show()
  }
  findViewById<Button>(R.id.copyActionHistory).setOnClickListener{
   val data=TeachOverlay.export(this)
   (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
    .setPrimaryClip(ClipData.newPlainText("Torima 操作履歴",data))
   Toast.makeText(this,"操作履歴をコピーしました（${data.length}文字）",Toast.LENGTH_LONG).show()
  }
  findViewById<Button>(R.id.copyLearnedRules).setOnClickListener{
   val data=LearnedActions.export(this)+"\n"+VisualLearnedActions.export(this)
   (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
    .setPrimaryClip(ClipData.newPlainText("Torima 学習済み操作",data))
   Toast.makeText(this,"学習済み操作をコピー（ノード${LearnedActions.count(this)}件＋画像${VisualLearnedActions.count(this)}件）",Toast.LENGTH_LONG).show()
  }
  findViewById<Button>(R.id.manageLearnedRules).setOnClickListener{
   PowlAccessibilityService.instance?.stopAutomaticOperation()
   val entries=LearnedRuleManager.entries(this)
   if(entries.isEmpty())Toast.makeText(this,"学習済みの操作はありません",Toast.LENGTH_SHORT).show()
   else AlertDialog.Builder(this)
    .setTitle("学習ルール：チェックあり＝有効")
    .setMultiChoiceItems(entries.map{it.title}.toTypedArray(),entries.map{it.enabled}.toBooleanArray()) {_,which,checked->
     LearnedRuleManager.setEnabled(this,entries[which].key,checked)
    }
    .setPositiveButton("閉じる",null).show()
  }
  findViewById<Button>(R.id.clearLearnedRules).setOnClickListener{
   AlertDialog.Builder(this)
    .setTitle("学習した自動操作をすべて削除？")
    .setMessage("学習した操作だけを削除します。通常の画面収集ログはそのまま残ります。")
    .setNegativeButton("キャンセル",null)
    .setPositiveButton("削除"){_,_->
     PowlAccessibilityService.instance?.stopAutomaticOperation()
     LearnedActions.clear(this)
     VisualLearnedActions.clear(this)
     Toast.makeText(this,"ノードと画像の学習ルールを削除しました",Toast.LENGTH_SHORT).show()
    }.show()
  }
  findViewById<Button>(R.id.clearLegacyPending).setOnClickListener{
   AlertDialog.Builder(this)
    .setTitle("古い未採用の学習例だけ削除？")
    .setMessage("過去の保留記録だけ削除します。現在の画像・ノード学習ルールは残ります。")
    .setNegativeButton("キャンセル",null)
    .setPositiveButton("削除"){_,_->
     LearnedActions.clearOldUnresolvedExamples(this)
     Toast.makeText(this,"過去の未採用記録のみ削除しました",Toast.LENGTH_SHORT).show()
    }.show()
  }
  findViewById<Button>(R.id.scanAd).setOnClickListener{runAdScan(false)}
  findViewById<Button>(R.id.scanAdTap).setOnClickListener{runAdScan(true)}
  findViewById<Button>(R.id.runSequence).setOnClickListener{
   val service=PowlAccessibilityService.instance
   if(service==null)Toast.makeText(this,"アクセシビリティをONにしてください",Toast.LENGTH_LONG).show()
   else{service.startSequence();Toast.makeText(this,"5秒以内にトリマ HOMEへ。紫ボタンが押せたか自動確認します",Toast.LENGTH_LONG).show()}
  }
  findViewById<Button>(R.id.stopSequence).setOnClickListener{PowlAccessibilityService.instance?.stopSequence()}
  findViewById<Button>(R.id.copyResults).setOnClickListener{
   (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("トリマ HOME result",results.text.toString()))
   Toast.makeText(this,"コピーしました",Toast.LENGTH_SHORT).show()
  }
 }
 private fun runAdScan(tap:Boolean){
  val s=PowlAccessibilityService.instance
  if(s==null){Toast.makeText(this,"アクセシビリティを有効にしてください",Toast.LENGTH_LONG).show();return}
  s.scheduleAdScan(tap)
  val hint=if(tap)"15秒以内に広告へ。識別できる×があれば1回タップします" else "15秒以内に広告へ。15/17/19秒で3回診断（操作なし）"
  Toast.makeText(this,hint,Toast.LENGTH_LONG).show()
 }
 private fun runTest(tap:Boolean){val s=PowlAccessibilityService.instance
  if(s==null){Toast.makeText(this,"アクセシビリティを有効にしてください",Toast.LENGTH_LONG).show();return}
  s.scheduleHomeTest(tap)
  Toast.makeText(this,"5秒以内にトリマ HOMEへ移動",Toast.LENGTH_LONG).show()
 }
 override fun onResume(){super.onResume();h.removeCallbacks(refresh);h.post(refresh)}
 override fun onPause(){h.removeCallbacks(refresh);super.onPause()}
}