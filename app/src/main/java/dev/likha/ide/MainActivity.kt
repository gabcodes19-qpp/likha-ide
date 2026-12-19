package dev.likha.ide

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** Entry point. The full IDE shell replaces this bootstrap in the next stage. */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
    }
}
