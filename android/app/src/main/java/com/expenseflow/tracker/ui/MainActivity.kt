package com.expenseflow.tracker.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.expenseflow.tracker.R
import com.expenseflow.tracker.data.UntrackedTransaction
import com.expenseflow.tracker.data.UntrackedTransactionsDb
import com.expenseflow.tracker.service.TransactionNotificationListener
import com.expenseflow.tracker.util.ChromeLauncher
import com.google.android.material.switchmaterial.SwitchMaterial
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var db: UntrackedTransactionsDb
    private lateinit var adapter: UntrackedAdapter
    private lateinit var statusText: TextView
    private lateinit var emptyView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        db = UntrackedTransactionsDb(this)
        statusText = findViewById(R.id.status_text)
        emptyView = findViewById(R.id.empty_view)

        val urlInput = findViewById<EditText>(R.id.input_server_url)
        urlInput.setText(ChromeLauncher.getServerUrl(this))

        findViewById<Button>(R.id.btn_save_url).setOnClickListener {
            ChromeLauncher.setServerUrl(this, urlInput.text.toString())
            Toast.makeText(this, "Saved website URL", Toast.LENGTH_SHORT).show()
        }

        val autoSwitch = findViewById<SwitchMaterial>(R.id.switch_auto_chrome)
        autoSwitch.isChecked = ChromeLauncher.isAutoChromeEnabled(this)
        autoSwitch.setOnCheckedChangeListener { _, isChecked ->
            ChromeLauncher.setAutoChromeEnabled(this, isChecked)
        }

        findViewById<Button>(R.id.btn_grant_access).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        findViewById<Button>(R.id.btn_simulate).setOnClickListener {
            val now = System.currentTimeMillis()
            val tx = UntrackedTransaction(
                sourcePackage = "com.bank.demo",
                title = "Coffee & Bagel",
                amount = 14.75,
                rawText = "Spent $14.75 at Coffee & Bagel",
                detectedAt = now
            )
            val id = db.insert(tx)
            refreshList()
            if (ChromeLauncher.isAutoChromeEnabled(this)) {
                db.updateStatus(id, UntrackedTransaction.STATUS_TRACKED)
                ChromeLauncher.openInChrome(this, tx.title, tx.amount, tx.rawText)
            }
        }

        val recycler = findViewById<RecyclerView>(R.id.recycler_untracked)
        recycler.layoutManager = LinearLayoutManager(this)
        adapter = UntrackedAdapter(
            onOpenChrome = { tx ->
                db.updateStatus(tx.id, UntrackedTransaction.STATUS_TRACKED)
                refreshList()
                ChromeLauncher.openInChrome(this, tx.title, tx.amount, tx.rawText)
            },
            onDismiss = { tx ->
                db.updateStatus(tx.id, UntrackedTransaction.STATUS_DISMISSED)
                refreshList()
            }
        )
        recycler.adapter = adapter

        requestPostNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        val enabled = isNotificationAccessEnabled()
        statusText.text = if (enabled) {
            "Notification access: Enabled (listening for transactions)"
        } else {
            "Notification access: Disabled — tap Notification Access to enable"
        }
        refreshList()
    }

    private fun refreshList() {
        val items = db.getUntracked()
        adapter.submit(items)
        emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun isNotificationAccessEnabled(): Boolean {
        val cn = ComponentName(this, TransactionNotificationListener::class.java)
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return flat != null && flat.contains(cn.flattenToString())
    }

    private fun requestPostNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }
    }

    private class UntrackedAdapter(
        private val onOpenChrome: (UntrackedTransaction) -> Unit,
        private val onDismiss: (UntrackedTransaction) -> Unit
    ) : RecyclerView.Adapter<UntrackedAdapter.TxViewHolder>() {

        private var items: List<UntrackedTransaction> = emptyList()

        fun submit(newItems: List<UntrackedTransaction>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TxViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_untracked_tx, parent, false)
            return TxViewHolder(view)
        }

        override fun onBindViewHolder(holder: TxViewHolder, position: Int) {
            val tx = items[position]
            holder.title.text = tx.title
            holder.amount.text = String.format(Locale.US, "$%.2f", tx.amount)
            val dateStr = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(tx.detectedAt))
            holder.meta.text = "${tx.sourcePackage} • $dateStr\n${tx.rawText}"
            holder.btnOpen.setOnClickListener { onOpenChrome(tx) }
            holder.btnDismiss.setOnClickListener { onDismiss(tx) }
        }

        override fun getItemCount(): Int = items.size

        class TxViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.tx_title)
            val amount: TextView = view.findViewById(R.id.tx_amount)
            val meta: TextView = view.findViewById(R.id.tx_meta)
            val btnOpen: Button = view.findViewById(R.id.btn_open_chrome)
            val btnDismiss: Button = view.findViewById(R.id.btn_dismiss)
        }
    }
}
