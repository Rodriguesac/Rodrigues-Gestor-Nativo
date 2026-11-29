package com.rodrigues.gestor.notifications

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.messaging.FirebaseMessaging
import com.rodrigues.gestor.data.GestorCredentials
import com.rodrigues.gestor.data.Order
import com.rodrigues.gestor.data.StatusGroups
import com.rodrigues.gestor.data.SupabaseOrdersApi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GestorConnectionService : Service() {
    private var orderListener: ListenerRegistration? = null
    private var firstSnapshot = true
    private val knownPending = mutableSetOf<String>()
    private val knownStatuses = mutableMapOf<String, String>()
    private var activeRingOrderId = ""
    private val acceptingIds = mutableSetOf<String>()

    override fun onCreate() {
        super.onCreate()
        GestorCredentials.load(this)
        NotificationHelper.createChannels(this)
        startForeground(
            CONNECTION_NOTIFICATION_ID,
            NotificationHelper.connectionNotification(this, "Conectando à central de pedidos…")
        )
        if (GestorCredentials.session.isBlank()) { stopSelf(); return }
        FirebaseMessaging.getInstance().token.addOnSuccessListener(DeviceRegistrar::register)
        listenOrders()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (GestorCredentials.session.isBlank()) GestorCredentials.load(this)
        if (GestorCredentials.session.isBlank()) { stopSelf(); return START_NOT_STICKY }
        if (orderListener == null) listenOrders()
        if (intent?.action == ACTION_ACCEPT_FROM_NOTIFICATION) {
            val id = intent.getStringExtra(OrderActionReceiver.EXTRA_ORDER_ID).orEmpty()
            acceptFromNotification(id)
        }
        return START_STICKY
    }

    private fun acceptFromNotification(orderId: String) {
        if (orderId.isBlank() || !acceptingIds.add(orderId)) return
        // The canonical backend validates order state, deadline and concurrency.
        SupabaseOrdersApi.updateStatus(
            orderId, "CONFIRMADO",
            onDone = {
                acceptingIds.remove(orderId)
                OrderRingService.stop(this)
                NotificationHelper.cancelOrder(this, orderId)
            },
            onError = { error ->
                acceptingIds.remove(orderId)
                NotificationHelper.showMessage(
                    this, "Pedido não confirmado",
                    error.message ?: "Abra o Gestor e confira o pedido.", orderId
                )
            },
        )
    }

    private fun listenOrders() {
        orderListener?.remove()
        orderListener = SupabaseOrdersApi.listenOrders(
            intervalMs = 5_000L,
            onData = { orders -> handleOrders(orders) },
            onError = {
                if (GestorCredentials.session.isBlank()) { OrderRingService.stop(this); stopSelf() }
                else updateConnectionNotification("Sem conexão • tentando novamente", knownPending.size)
            }
        )
    }

    private fun handleOrders(orders: List<Order>) {
        val currentStatuses = orders.associate { it.id to it.status.uppercase(Locale.ROOT) }

        if (!firstSnapshot) {
            orders.forEach { order ->
                val status = currentStatuses[order.id].orEmpty()
                val previous = knownStatuses[order.id]
                if (previous != null && previous !in CANCELED_STATUSES && status in CANCELED_STATUSES) {
                    val reason = sequenceOf("motivoCancelamento", "detalheCancelamento")
                        .mapNotNull { order.raw[it]?.toString() }
                        .firstOrNull { it.isNotBlank() }
                        ?: "Cancelado pelo cliente"
                    NotificationHelper.showCancellation(
                        this,
                        order.id,
                        order.number,
                        order.clientName,
                        reason
                    )
                }
            }
        }

        val now = System.currentTimeMillis()
        val pending = orders
            .filter {
                it.status.uppercase(Locale.ROOT) in StatusGroups.NEW &&
                    it.createdMillis > 0L &&
                    now - it.createdMillis <= 15 * 60_000L
            }
            .map {
                PendingOrder(
                    id = it.id,
                    number = it.number,
                    client = it.clientName,
                    createdAt = it.createdMillis
                )
            }
            .sortedBy { if (it.createdAt > 0L) it.createdAt else Long.MAX_VALUE }

        val pendingIds = pending.map { it.id }.toSet()
        val target = if (firstSnapshot) {
            pending.firstOrNull()
        } else {
            pending.firstOrNull { it.id !in knownPending }
        }

        firstSnapshot = false
        knownPending.clear()
        knownPending.addAll(pendingIds)
        knownStatuses.clear()
        knownStatuses.putAll(currentStatuses)

        updateConnectionNotification(
            "Supabase atualizado às ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())}",
            pending.size
        )

        val nextRing = when {
            target != null -> target
            activeRingOrderId.isNotBlank() && activeRingOrderId !in pendingIds -> pending.firstOrNull()
            else -> null
        }
        nextRing?.let {
            activeRingOrderId = it.id
            OrderRingService.start(this, it.id, it.number, it.client)
        }
        if (pending.isEmpty()) {
            activeRingOrderId = ""
            OrderRingService.stop(this)
        }
    }

    private fun updateConnectionNotification(detail: String, pendingCount: Int) {
        try {
            NotificationManagerCompat.from(this).notify(
                CONNECTION_NOTIFICATION_ID,
                NotificationHelper.connectionNotification(this, detail, pendingCount)
            )
        } catch (_: SecurityException) {
        }
    }

    override fun onDestroy() {
        orderListener?.remove()
        orderListener = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private data class PendingOrder(
        val id: String,
        val number: String,
        val client: String,
        val createdAt: Long,
    )

    companion object {
        const val CONNECTION_NOTIFICATION_ID = 9901
        const val ACTION_ACCEPT_FROM_NOTIFICATION = "com.rodrigues.gestor.ACCEPT_VIA_SUPABASE"
        private val CANCELED_STATUSES = setOf("CANCELADO", "CANCELADA", "CANCELED", "CANCELLED")

        fun start(context: Context) {
            GestorCredentials.load(context)
            if (GestorCredentials.session.isBlank()) return
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, GestorConnectionService::class.java)
                )
            } catch (_: Throwable) {
            }
        }
    }
}
