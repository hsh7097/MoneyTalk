package com.sanha.moneytalk.core.notification

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.TaskStackBuilder
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditArgs
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget

/** 거래별 PendingIntent 식별과 상세 화면/알림 액션 연결을 담당한다. */
internal object TransactionNotificationIntents {
    const val ACTION_DELETE = "com.sanha.moneytalk.action.DELETE_TRANSACTION_NOTIFICATION"
    const val ACTION_EXCLUDE_FROM_STATS = "com.sanha.moneytalk.action.EXCLUDE_TRANSACTION_NOTIFICATION_FROM_STATS"

    fun expense(context: Context, id: Long): PendingIntent = create(
        context, "expense", id, TransactionEditActivity.createIntent(context, expenseId = id)
    )

    fun income(context: Context, id: Long): PendingIntent = create(
        context, "income", id, TransactionEditActivity.createIntent(context, incomeId = id)
    )

    fun openedExpenseId(intent: Intent): Long? {
        val uri = intent.data ?: return null
        if (uri.scheme != "moneytalk" || uri.authority != "transaction") return null
        val path = uri.pathSegments
        if (path.size != 2 || path[0] != "expense") return null
        return path[1].toLongOrNull()?.takeIf {
            it > 0 && it == intent.getLongExtra(TransactionEditArgs.EXPENSE_ID, -1L)
        }
    }

    fun deleteExpense(context: Context, id: Long): PendingIntent =
        createAction(context, "expense", id, ACTION_DELETE, "delete")

    fun deleteIncome(context: Context, id: Long): PendingIntent =
        createAction(context, "income", id, ACTION_DELETE, "delete")

    fun excludeExpense(context: Context, id: Long): PendingIntent =
        createAction(context, "expense", id, ACTION_EXCLUDE_FROM_STATS, "exclude-from-stats")

    fun deleteTarget(intent: Intent): TransactionTarget? = actionTarget(intent, ACTION_DELETE, "delete")

    fun excludeTarget(intent: Intent): TransactionTarget.Expense? =
        actionTarget(intent, ACTION_EXCLUDE_FROM_STATS, "exclude-from-stats") as? TransactionTarget.Expense

    private fun actionTarget(intent: Intent, action: String, operation: String): TransactionTarget? {
        if (intent.action != action) return null
        val uri = intent.data ?: return null
        if (uri.scheme != "moneytalk" || uri.authority != "transaction") return null
        val path = uri.pathSegments
        if (path.size != 3 || path[2] != operation) return null
        val id = path[1].toLongOrNull()?.takeIf { it > 0L } ?: return null
        return when (path[0]) {
            "expense" -> TransactionTarget.Expense(id)
            "income" -> TransactionTarget.Income(id)
            else -> null
        }
    }

    private fun createAction(context: Context, type: String, id: Long, action: String, operation: String): PendingIntent {
        require(id > 0L) { "A transaction notification requires a persisted row ID" }
        val intent = Intent(context, TransactionNotificationActionReceiver::class.java).apply {
            this.action = action
            data = Uri.Builder().scheme("moneytalk").authority("transaction")
                .appendPath(type).appendPath(id.toString()).appendPath(operation).build()
        }
        return PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun create(context: Context, type: String, id: Long, intent: Intent): PendingIntent {
        require(id > 0L) { "A transaction notification requires a persisted row ID" }
        // extras는 PendingIntent 식별에 사용되지 않는다. 타입과 Long ID를 URI로 구분한다.
        intent.data = Uri.Builder().scheme("moneytalk").authority("transaction")
            .appendPath(type).appendPath(id.toString()).build()
        // 홈 → 상세의 back stack을 구성하고 새 ViewModel로 해당 거래를 로드한다.
        return requireNotNull(TaskStackBuilder.create(context)
            .addNextIntentWithParentStack(intent)
            .getPendingIntent(0, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
    }
}
