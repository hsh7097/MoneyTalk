package com.sanha.moneytalk.feature.spendingalert

import android.app.AlertDialog
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.model.Category

/** 검색해도 이전 선택은 유지한다. 전체 수신은 '전체'를 명시적으로 고른 경우에만 저장한다. */
internal fun Context.showSpendingTargets(
    options: SpendingAlertOptions,
    available: List<String>,
    save: (Set<String>) -> Unit
) {
    val byStore = options.basis == SpendingBasis.MERCHANT
    val selected = options.selection.toMutableSet()
    var all = selected.isEmpty()
    val choices = (selected + available).toMutableSet()
    if (byStore && choices.isEmpty()) {
        choices.addAll(listOf(
            R.string.spending_alert_demo_delivery, R.string.spending_alert_demo_shopping,
            R.string.spending_alert_demo_merchant_alt, R.string.spending_alert_demo_yogiyo
        ).map { AlertMerchant.display(getString(it)) })
    }
    val keys = if (byStore) choices.associateWith(AlertMerchant::key).toMutableMap() else mutableMapOf()
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dip(16), dip(6), dip(16), 0)
    }
    val input = EditText(this).apply {
        setSingleLine()
        setHint(R.string.spending_alert_search)
        filters = arrayOf(InputFilter.LengthFilter(64))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    if (byStore) form.addView(input)
    val list = ListView(this).apply {
        choiceMode = ListView.CHOICE_MODE_MULTIPLE
        divider = null
    }
    form.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, form.dip(332)))
    val allLabel = getString(if (byStore) R.string.spending_alert_all_merchants else R.string.spending_alert_all_categories)
    val food = Category.FOOD.displayName
    val delivery = Category.DELIVERY.displayName
    val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_multiple_choice, mutableListOf())
    list.adapter = adapter
    var shown = emptyList<String>()
    fun checks() {
        list.clearChoices()
        list.setItemChecked(0, all)
        shown.forEachIndexed { i, name -> if (name in selected) list.setItemChecked(i + 1, true) }
    }
    fun refresh() {
        val query = AlertMerchant.display(input.text.toString())
        val key = AlertMerchant.key(query)
        val matches = if (key.isEmpty()) choices.toList() else choices.filter { keys.getValue(it).contains(key) }
        val add = key.isNotEmpty() && matches.none { keys[it] == key }
        shown = if (add) listOf(query) + matches else matches
        val labels = shown.mapIndexed { index, name ->
            when {
                add && index == 0 -> getString(R.string.spending_alert_add_merchant, name)
                !byStore && name == food -> getString(R.string.spending_alert_food)
                !byStore && name == delivery -> getString(R.string.spending_alert_delivery_only)
                else -> name
            }
        }
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.add(allLabel)
        adapter.addAll(labels)
        adapter.notifyDataSetChanged()
        checks()
        list.setSelection(0)
    }
    list.setOnItemClickListener { _, _, index, _ ->
        if (index == 0) {
            all = true
            selected.clear()
        } else {
            val name = shown[index - 1]
            all = false
            if (!selected.remove(name)) {
                if (!byStore && name == food) selected.remove(delivery)
                if (!byStore && name == delivery) selected.remove(food)
                selected.add(name)
                if (choices.add(name)) {
                    keys[name] = AlertMerchant.key(name)
                    input.text.clear()
                }
            }
        }
        checks()
    }
    input.doAfterTextChanged { refresh() }
    refresh()
    val dialog = AlertDialog.Builder(this)
        .setTitle(if (byStore) R.string.spending_alert_merchants else R.string.spending_alert_categories)
        .setView(form)
        .setPositiveButton(R.string.common_confirm, null)
        .setNegativeButton(R.string.common_cancel, null)
        .create()
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        if (!all && selected.isEmpty()) {
            Toast.makeText(this, R.string.spending_alert_choose_hint, Toast.LENGTH_SHORT).show()
        } else {
            save(selected.toSet())
            dialog.dismiss()
        }
    }
}

internal fun Context.showSpendingMinimum(amount: Int, save: (Int) -> Unit) {
    val input = EditText(this).apply {
        setSingleLine()
        inputType = InputType.TYPE_CLASS_NUMBER
        filters = arrayOf(InputFilter.LengthFilter(9))
        setHint(R.string.spending_alert_min_any)
        if (amount > 0) setText(amount.toString())
        selectAll()
    }
    val form = LinearLayout(this).apply {
        setPadding(dip(22), dip(8), dip(22), 0)
        addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(android.widget.TextView(context).apply { setText(R.string.spending_alert_min_unit) })
    }
    AlertDialog.Builder(this)
        .setTitle(R.string.spending_alert_min_title)
        .setMessage(R.string.spending_alert_min_hint)
        .setView(form)
        .setPositiveButton(R.string.common_confirm) { _, _ -> save(input.text.toString().toIntOrNull() ?: 0) }
        .setNeutralButton(R.string.spending_alert_min_any) { _, _ -> save(0) }
        .setNegativeButton(R.string.common_cancel, null)
        .show()
}
