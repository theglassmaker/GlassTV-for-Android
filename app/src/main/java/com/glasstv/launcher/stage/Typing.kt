package com.glasstv.launcher.stage

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/**
 * The TV's own keyboard, typing into a field that isn't seen: what's typed is
 * drawn by the stage, like everything else. On the main thread.
 */
class Typing(private val activity: Activity) {
    var on = false; private set
    private var said: (String) -> Unit = {}
    private var done: (String?) -> Unit = {}
    private val keyboard get() = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    @SuppressLint("AppCompatCustomView")
    private inner class Field(c: Context) : EditText(c) {
        /** Back puts the keyboard away, and that's the end of typing. */
        override fun onKeyPreIme(code: Int, e: KeyEvent): Boolean { if (code == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP && on) { finish(null); return true }; return super.onKeyPreIme(code, e) }
    }

    val field: EditText = Field(activity).apply {
        alpha = 0f; background = null; isFocusable = false; isFocusableInTouchMode = false; imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN; setSingleLine()
        addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit; override fun afterTextChanged(s: Editable?) { if (on) said(s.toString()) } })
        setOnEditorActionListener { _, _, _ -> finish(text.toString()); true }
    }

    fun start(text: String, words: Boolean, said: (String) -> Unit, done: (String?) -> Unit) {
        this.said = said; this.done = done; on = false
        field.inputType = InputType.TYPE_CLASS_TEXT or (if (words) InputType.TYPE_TEXT_FLAG_CAP_WORDS else 0); field.isFocusable = true; field.isFocusableInTouchMode = true; field.setText(text); field.setSelection(text.length); field.requestFocus(); on = true
        field.postDelayed({ if (on) keyboard.showSoftInput(field, 0) }, 120)
    }

    private fun finish(text: String?) { if (!on) return; on = false; keyboard.hideSoftInputFromWindow(field.windowToken, 0); field.clearFocus(); field.isFocusable = false; val d = done; done = {}; said = {}; d(text) }
    fun stop() = finish(null)
}
