package SmartSecurity.gatetrackapplication.ui.admin

import SmartSecurity.gatetrackapplication.data.model.EntryLog
import SmartSecurity.gatetrackapplication.data.model.meansText
import SmartSecurity.gatetrackapplication.databinding.ActivityVisitorsBinding
import SmartSecurity.gatetrackapplication.databinding.ItemVisitorBinding
import SmartSecurity.gatetrackapplication.ui.guard.NewEntryActivity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VisitorRow(
    val title: String,
    val detail: String,
    val badge: String,
    val color: String,
    val action: String? = null,
    val onAction: (() -> Unit)? = null
)

class VisitorAdapter : RecyclerView.Adapter<VisitorAdapter.VH>() {
    private var rows: List<VisitorRow> = emptyList()

    fun submit(list: List<VisitorRow>) {
        rows = list
        notifyDataSetChanged()
    }

    class VH(val b: ItemVisitorBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemVisitorBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = rows.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val r = rows[position]
        h.b.tvName.text = r.title
        h.b.tvDetail.text = r.detail
        h.b.tvBadge.text = r.badge
        h.b.tvBadge.setTextColor(Color.parseColor(r.color))
        if (r.action != null && r.onAction != null) {
            h.b.btnAction.visibility = View.VISIBLE
            h.b.btnAction.text = r.action
            h.b.btnAction.setOnClickListener { r.onAction.invoke() }
        } else {
            h.b.btnAction.visibility = View.GONE
        }
    }
}

class VisitorsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVisitorsBinding
    private val adapter = VisitorAdapter()
    private val db = FirebaseFirestore.getInstance()
    private var entryListener: ListenerRegistration? = null
    private var expectedListener: ListenerRegistration? = null

    private var entries: List<EntryLog> = emptyList()
    private var expected: List<DocumentSnapshot> = emptyList()
    private var selected = 0
    private var canAct = false

    private val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
    private val names = listOf("Expected", "At gate", "Inside", "Left")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVisitorsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        canAct = intent.getBooleanExtra("canAct", false)

        binding.rvVisitors.layoutManager = LinearLayoutManager(this)
        binding.rvVisitors.adapter = adapter
        binding.btnBack.setOnClickListener { finish() }

        names.forEach { binding.tabs.addTab(binding.tabs.newTab().setText(it)) }
        binding.tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                selected = tab.position
                render()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
    }

    override fun onStart() {
        super.onStart()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

        entryListener = db.collection("entryLogs")
            .whereEqualTo("direction", "ENTRY")
            .addSnapshotListener { snap, _ ->
                entries = (snap?.toObjects(EntryLog::class.java) ?: emptyList())
                    .filter { it.entryType == "VISITOR" }
                render()
            }

        expectedListener = db.collection("preApprovals")
            .whereEqualTo("expectedDate", today)
            .addSnapshotListener { snap, _ ->
                expected = (snap?.documents ?: emptyList())
                    .filter { it.getBoolean("used") != true }
                render()
            }
    }

    override fun onStop() {
        super.onStop()
        entryListener?.remove()
        expectedListener?.remove()
    }

    private fun details(e: EntryLog): String {
        val sb = StringBuilder("Address: ${e.unitNumber}")
        val means = e.meansText()
        if (means.isNotBlank()) sb.append("\nTransport: $means")
        if (e.purpose.isNotBlank()) sb.append("\nPurpose: ${e.purpose}")
        e.timestamp?.let { sb.append("\nArrived: ${fmt.format(it)}") }
        e.exitTime?.let { sb.append("\nLeft: ${fmt.format(it)}") }
        if (e.preApproved) sb.append("\nExpected visitor")
        return sb.toString()
    }

    private fun letIn(e: EntryLog) {
        db.collection("entryLogs").document(e.logId).update("presence", "INSIDE")
            .addOnFailureListener {
                Toast.makeText(this, "Could not update: ${it.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun render() {
        val atGate = entries
            .filter {
                (it.status == "PENDING") ||
                        (it.status == "APPROVED" && it.presence.isBlank())
            }
            .sortedByDescending { it.timestamp?.time ?: Long.MAX_VALUE }
        val inside = entries
            .filter { it.status == "APPROVED" && it.presence == "INSIDE" }
            .sortedByDescending { it.timestamp?.time ?: Long.MAX_VALUE }
        val left = entries
            .filter { it.presence == "LEFT" }
            .sortedByDescending { it.exitTime?.time ?: 0L }
            .take(100)

        val counts = listOf(expected.size, atGate.size, inside.size, left.size)
        names.forEachIndexed { i, n -> binding.tabs.getTabAt(i)?.text = "$n (${counts[i]})" }
        binding.tvSummary.text =
            "Expected ${counts[0]}  •  At gate ${counts[1]}  •  Inside ${counts[2]}  •  Left ${counts[3]}"

        val rows: List<VisitorRow> = when (selected) {
            0 -> expected.map { d ->
                val name = d.getString("visitorName").orEmpty().ifBlank { "Unknown" }
                val address = d.getString("unitNumber").orEmpty()
                val purpose = d.getString("purpose").orEmpty()
                val sb = StringBuilder("Address: $address")
                if (purpose.isNotBlank()) sb.append("\nPurpose: $purpose")
                VisitorRow(
                    name, sb.toString(), "EXPECTED", "#EF6C00",
                    if (canAct) "ARRIVED: RECORD ENTRY" else null,
                    if (canAct) {
                        {
                            startActivity(
                                Intent(this, NewEntryActivity::class.java)
                                    .putExtra("name", name)
                                    .putExtra("address", address)
                                    .putExtra("purpose", purpose)
                            )
                        }
                    } else null
                )
            }

            1 -> atGate.map { e ->
                val approved = e.status == "APPROVED"
                VisitorRow(
                    e.visitorName.ifBlank { "Unknown" }, details(e),
                    if (approved) "APPROVED" else "WAITING",
                    if (approved) "#2E7D32" else "#EF6C00",
                    if (approved && canAct) "LET IN" else null,
                    if (approved && canAct) ({ letIn(e) }) else null
                )
            }

            2 -> inside.map { e ->
                VisitorRow(e.visitorName.ifBlank { "Unknown" }, details(e), "INSIDE", "#2E7D32")
            }

            else -> left.map { e ->
                VisitorRow(e.visitorName.ifBlank { "Unknown" }, details(e), "LEFT", "#546E7A")
            }
        }

        adapter.submit(rows)
        binding.tvEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
    }
}