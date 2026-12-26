package com.aadash.nav

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import com.aadash.stats.R

class NavScreensScreen(carContext: CarContext, private val navScreen: NavScreen) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()
        val count = navScreen.screenCount()
        for (i in 0 until count) {
            val name = NavLayoutStore.screenName(carContext, i)
            val row = Row.Builder()
                .setTitle(name)
                .setOnClickListener {
                    NavScreen.currentIndex = i
                    navScreen.invalidate()
                    screenManager.pop()
                }
                .build()
            listBuilder.addItem(row)
        }

        // Новая страница приборов — копия текущей, с автоматическим именем; имя меняется в редакторе на телефоне.
        val add = Row.Builder()
            .setTitle(carContext.getString(R.string.nav_add_layout))
            .setOnClickListener {
                val layout = NavLayoutStore.layout
                val oldDashCount = NavLayoutStore.dashCount()
                val wasGraph = NavScreen.currentIndex >= oldDashCount
                val src = layout.formsForDash(NavScreen.currentIndex) ?: layout.forms
                val copy = HashMap<String, NavForm>()
                for ((k, f) in src) copy[k] = NavForm(ArrayList(f.items))
                val name = carContext.getString(R.string.nav_dash_default_fmt, layout.dashes.size + 2)
                val updated = layout.copy(
                    dashes = layout.dashes + NavDash("d" + System.currentTimeMillis(), name, copy)
                )
                NavLayoutStore.save(carContext, updated)
                // Новая раскладка сдвигает графики на +1: если смотрели график, остаёмся на нём,
                // если раскладку — открываем новую страницу.
                NavScreen.currentIndex = if (wasGraph) NavScreen.currentIndex + 1 else oldDashCount
                navScreen.invalidate()
                screenManager.pop()
            }
            .build()
        listBuilder.addItem(add)

        val back = Action.Builder()
            .setTitle(carContext.getString(R.string.nav_back))
            .setOnClickListener { screenManager.pop() }
            .build()

        return ListTemplate.Builder()
            .setSingleList(listBuilder.build())
            .setTitle(carContext.getString(R.string.nav_screens_title))
            .setHeaderAction(back)
            .build()
    }
}
