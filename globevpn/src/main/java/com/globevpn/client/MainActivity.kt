package com.globevpn.client

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.os.*
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.*
import de.blinkt.openvpn.api.IOpenVPNAPIService
import de.blinkt.openvpn.api.IOpenVPNStatusCallback
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    data class Relay(val host:String,val ip:String,val country:String,val code:String,val speed:Long,val ping:Long,val sessions:Int,val config:String) {
        fun display():String = country + " (" + code + ") • " +
            String.format(Locale.US,"%.1f",speed/1000000.0) + " Mbps • " +
            (if(ping<0) "?" else ping.toString()) + " ms • " + sessions + " users"
    }
    private val executor=Executors.newSingleThreadExecutor()
    private val handler=Handler(Looper.getMainLooper())
    private val relays= mutableListOf<Relay>()
    private val shown= mutableListOf<Relay>()
    private lateinit var status:TextView
    private lateinit var filter:EditText
    private lateinit var rows:ListView
    private lateinit var adapter:ArrayAdapter<String>
    private lateinit var progress:ProgressBar
    private var api:IOpenVPNAPIService?=null
    private var bound=false
    private var pending:String?=null
    private var pendingTitle:String?=null

    private val callback=object:IOpenVPNStatusCallback.Stub(){
        override fun newStatus(uuid:String?,state:String?,message:String?,level:String?){
            handler.post { status.text="VPN: " + (state ?: "") + " " + (message ?: "") }
        }
    }
    private val serviceConnection=object:ServiceConnection{
        override fun onServiceConnected(name:ComponentName?,binder:IBinder?){
            api=IOpenVPNAPIService.Stub.asInterface(binder)
            try {
                val grant=api?.prepare(packageName)
                if(grant==null){ api?.registerStatusCallback(callback); status.text="OpenVPN engine ready. Select a relay." }
                else startActivityForResult(grant,REQUEST_API)
            }catch(e:Exception){status.text="OpenVPN authorization error: "+e.message}
        }
        override fun onServiceDisconnected(name:ComponentName?){api=null;status.text="OpenVPN engine disconnected"}
    }

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,24,24,12)}
        root.addView(TextView(this).apply{text="GlobeVPN";textSize=28f;setTypeface(null,1)})
        root.addView(TextView(this).apply{text="Free community VPN relays";textSize=14f})
        status=TextView(this).apply{text="Loading server directory…";setPadding(8,16,8,16)}
        root.addView(status)
        val controls=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        filter=EditText(this).apply{hint="Filter by country or IP";setSingleLine(true)}
        controls.addView(filter,LinearLayout.LayoutParams(0,56,1f))
        controls.addView(Button(this).apply{text="Refresh";setOnClickListener{loadServers()}})
        root.addView(controls)
        progress=ProgressBar(this).apply{visibility=View.GONE}
        root.addView(progress)
        rows=ListView(this)
        adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1, mutableListOf<String>())
        rows.adapter=adapter
        root.addView(rows,LinearLayout.LayoutParams(-1,0,1f))
        root.addView(TextView(this).apply{
            text="Volunteer-operated servers may monitor or log traffic. Do not use them for banking or sensitive accounts."
            textSize=12f
        })
        setContentView(root)
        filter.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){applyFilter()}
            override fun afterTextChanged(s:Editable?){}
        })
        rows.setOnItemClickListener{_,_,position,_ -> if(position in shown.indices) confirm(shown[position])}
        loadServers()
    }

    private fun loadServers(){
        progress.visibility=View.VISIBLE
        status.text="Updating VPN Gate directory…"
        executor.execute{
            try{
                val c=URL("https://www.vpngate.net/api/iphone/").openConnection() as HttpURLConnection
                c.connectTimeout=15000;c.readTimeout=20000
                val body=try{BufferedReader(InputStreamReader(c.inputStream,"UTF-8")).use{it.readText()}}finally{c.disconnect()}
                val result=parse(body).sortedByDescending{it.speed}
                handler.post{
                    relays.clear();relays.addAll(result);applyFilter()
                    progress.visibility=View.GONE
                    status.text="Loaded "+relays.size+" public relays. Tap one to connect."
                }
            }catch(e:Exception){handler.post{progress.visibility=View.GONE;status.text="Directory error: "+e.message}}
        }
    }

    private fun parse(text:String):List<Relay>{
        val lines=text.lines()
        val marker=lines.indexOfFirst{it.trim()=="*vpn_servers"}
        if(marker<0||marker+1>=lines.size)return emptyList()
        val headers=csv(lines[marker+1]).mapIndexed{i,v->if(i==0)v.removePrefix("#").trim() else v.trim()}
        val idx=headers.withIndex().associate{it.value to it.index}
        fun get(r:List<String>,key:String)=r.getOrNull(idx[key]?:-1)?.trim().orEmpty()
        return lines.drop(marker+2).mapNotNull{line->
            if(line.isBlank()||line.startsWith("*"))return@mapNotNull null
            val r=csv(line);val encoded=get(r,"OpenVPN_ConfigData_Base64")
            if(encoded.isBlank())return@mapNotNull null
            try{
                val cfg=String(android.util.Base64.decode(encoded,android.util.Base64.DEFAULT),Charsets.UTF_8)
                Relay(get(r,"HostName"),get(r,"IP"),get(r,"CountryLong"),get(r,"CountryShort"),
                    get(r,"Speed").toLongOrNull()?:0L,get(r,"Ping").toLongOrNull()?:-1L,
                    get(r,"NumVpnSessions").toIntOrNull()?:0,prepareConfig(cfg))
            }catch(_:Exception){null}
        }
    }
    private fun csv(line:String):List<String>{
        val out= mutableListOf<String>();val cell=StringBuilder();var quoted=false;var i=0
        while(i<line.length){val ch=line[i];when{
            ch=='"'&&quoted&&i+1<line.length&&line[i+1]=='"'->{cell.append('"');i++}
            ch=='"'->quoted=!quoted
            ch==','&&!quoted->{out.add(cell.toString());cell.setLength(0)}
            else->cell.append(ch)
        };i++};out.add(cell.toString());return out
    }
    private fun prepareConfig(raw:String):String{
        val forbidden=setOf("daemon","log","log-append","writepid","management","plugin","up","down","route-up","ipchange","client-connect","client-disconnect","auth-user-pass")
        val clean=raw.lines().filter{line->
            val directive=line.trim().substringBefore(' ').toLowerCase(Locale.US)
            directive !in forbidden
        }.joinToString("\n").trim()
        return clean+"\n<auth-user-pass>\nvpn\nvpn\n</auth-user-pass>\n"
    }
    private fun applyFilter(){
        val q=filter.text.toString().trim().toLowerCase(Locale.US)
        shown.clear();shown.addAll(relays.filter{q.isEmpty()||it.country.toLowerCase(Locale.US).contains(q)||it.code.toLowerCase(Locale.US).contains(q)||it.host.toLowerCase(Locale.US).contains(q)||it.ip.contains(q)})
        adapter.clear();adapter.addAll(shown.map{it.display()});adapter.notifyDataSetChanged()
    }
    private fun confirm(relay:Relay){
        if(api==null){
            AlertDialog.Builder(this).setTitle("OpenVPN for Android required")
                .setMessage("Install the official OpenVPN for Android app. GlobeVPN controls its real OpenVPN tunnel through the documented remote API.")
                .setPositiveButton("OK",null).show();return
        }
        AlertDialog.Builder(this).setTitle("Connect to "+relay.country)
            .setMessage("Server: "+relay.host+"\nReported speed: "+(relay.speed/1000000)+" Mbps\n\nThis volunteer relay may monitor or log traffic.")
            .setNegativeButton("Cancel",null).setPositiveButton("Connect"){_,_->connect(relay)}.show()
    }
    private fun connect(relay:Relay){
        pending=relay.config;pendingTitle=relay.country+" "+relay.host
        try{val grant=api?.prepareVPNService();if(grant!=null)startActivityForResult(grant,REQUEST_VPN)else startPending()}
        catch(e:Exception){status.text="VPN setup failed: "+e.message}
    }
    private fun startPending(){
        try{api?.startVPN(pending);status.text="Starting tunnel: "+(pendingTitle?: "selected relay")}
        catch(e:Exception){status.text="Connection failed: "+e.message}
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode==RESULT_OK){
            if(requestCode==REQUEST_API)try{api?.registerStatusCallback(callback)}catch(_:Exception){}
            if(requestCode==REQUEST_API||requestCode==REQUEST_VPN)startPending()
        }else if(requestCode==REQUEST_API||requestCode==REQUEST_VPN)status.text="VPN permission was not granted."
    }
    override fun onStart(){super.onStart();bound=bindService(Intent(IOpenVPNAPIService::class.java.name).setPackage(OPENVPN_PACKAGE),serviceConnection,Context.BIND_AUTO_CREATE)}
    override fun onStop(){if(bound){try{api?.unregisterStatusCallback(callback)}catch(_:Exception){};unbindService(serviceConnection);bound=false};api=null;super.onStop()}
    override fun onDestroy(){executor.shutdownNow();super.onDestroy()}
    companion object{private const val OPENVPN_PACKAGE="de.blinkt.openvpn";private const val REQUEST_API=1001;private const val REQUEST_VPN=1002}
}