package com.dashlive.app

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** Monta a lista rolável de um diálogo de ajustes, com alvos de toque grandes. [accent] = cor dos títulos. */
internal class Form(private val c: Context, private val accent: Int) {
    private val dp = c.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    val box = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(22), px(8), px(22), px(8))
    }

    /** A lista com rolagem: é ela que vai no diálogo. */
    val view: View = ScrollView(c).apply { addView(box) }

    fun section(title: String) {
        box.addView(TextView(c).apply {
            text = title.uppercase()
            textSize = 13f
            letterSpacing = 0.08f
            setTextColor(accent)
            setPadding(0, px(if (box.childCount == 0) 4 else 22), 0, px(4))
        })
    }

    /** Explicação em letra menor, embaixo do que ela explica. */
    fun note(text: String) {
        box.addView(TextView(c).apply { this.text = text; textSize = 13f; alpha = 0.7f })
    }

    fun line(text: String) {
        box.addView(TextView(c).apply { this.text = text; textSize = 15f })
    }

    fun label(text: String): TextView = TextView(c).apply {
        this.text = text
        setPadding(0, px(10), 0, 0)
    }.also { box.addView(it) }

    fun check(text: String, on: Boolean): CheckBox = CheckBox(c).apply {
        this.text = text
        isChecked = on
        minHeight = px(48)
    }.also { box.addView(it) }

    /** Uma escolha entre várias; devolve como ler a escolhida. */
    fun <T> radios(options: List<Pair<T, String>>, current: T, vertical: Boolean = false): () -> T {
        val group = RadioGroup(c).apply { orientation = if (vertical) RadioGroup.VERTICAL else RadioGroup.HORIZONTAL }
        val ids = options.map { View.generateViewId() }
        for ((i, o) in options.withIndex()) {
            group.addView(RadioButton(c).apply { id = ids[i]; text = o.second; minHeight = px(48) })
        }
        group.check(ids[options.indexOfFirst { it.first == current }.coerceAtLeast(0)])
        box.addView(group)
        return { options[ids.indexOf(group.checkedRadioButtonId).coerceAtLeast(0)].first }
    }

    /** De 0 a 100, com o valor escrito em cima ([text]). */
    fun slider(value: Int, text: (Int) -> String): SeekBar {
        val label = label(text(value))
        return SeekBar(c).apply {
            max = 100
            progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { label.text = text(p) }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }.also { box.addView(it) }
    }

    fun field(hint: String, value: String): EditText = EditText(c).apply {
        this.hint = hint
        setText(value)
    }.also { box.addView(it) }

    fun button(text: String, act: () -> Unit): Button = Button(c).apply {
        this.text = text
        isAllCaps = false
        minHeight = px(48)
        setOnClickListener { act() }
    }.also { box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) }) }

    /** Botões lado a lado, dois por linha. */
    fun buttons(items: List<Pair<String, () -> Unit>>) {
        for (pair in items.chunked(2)) {
            val row = LinearLayout(c)
            for ((i, it) in pair.withIndex()) {
                row.addView(Button(c).apply {
                    text = it.first
                    isAllCaps = false
                    setOnClickListener { _ -> it.second() }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = px(4); if (i > 0) marginStart = px(8) })
            }
            box.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }
}
