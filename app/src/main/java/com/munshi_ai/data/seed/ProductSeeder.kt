package com.munshi_ai.data.seed

import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.NewProduct

object ProductSeeder {
    private val categories = listOf(
        "Grocery", "Dairy", "Beverages", "Snacks", "Household", "Personal Care",
        "Stationery", "Tobacco", "Frozen", "Bakery", "Produce", "Meat", "Spices",
        "Cooking Oil", "Tea & Coffee", "Confectionery", "Baby Care", "Pet Care",
        "Electronics Accessories", "Misc",
    )

    private data class Sample(
        val name: String,
        val unit: String,
        val sellingPrice: Double,
        val costPrice: Double,
        val lowStockThreshold: Double,
        val openingStock: Double,
        val categoryName: String,
        val aliases: List<String>,
    )

    private val samples = listOf(
        Sample("Basmati Rice", "kg", 320.0, 280.0, 5.0, 50.0, "Grocery", listOf("chawal", "rice")),
        Sample("Wheat Flour", "kg", 110.0, 95.0, 10.0, 100.0, "Grocery", listOf("atta", "flour")),
        Sample("Sugar", "kg", 140.0, 125.0, 5.0, 60.0, "Grocery", listOf("cheeni", "sugar")),
        Sample("Cooking Oil", "liter", 520.0, 480.0, 3.0, 25.0, "Cooking Oil", listOf("oil", "tel")),
        Sample("Milk", "liter", 220.0, 190.0, 5.0, 40.0, "Dairy", listOf("doodh", "milk")),
        Sample("Yogurt", "kg", 260.0, 230.0, 3.0, 20.0, "Dairy", listOf("dahi", "yogurt")),
        Sample("Eggs", "dozen", 360.0, 320.0, 2.0, 15.0, "Dairy", listOf("ande", "eggs")),
        Sample("Tea (Loose)", "kg", 1800.0, 1600.0, 1.0, 8.0, "Tea & Coffee", listOf("chai", "tea")),
        Sample("Nescafe", "jar", 950.0, 880.0, 2.0, 10.0, "Tea & Coffee", listOf("coffee", "nescafe")),
        Sample("Cola Drink", "bottle", 120.0, 95.0, 10.0, 48.0, "Beverages", listOf("cola", "drink")),
        Sample("Mineral Water", "bottle", 60.0, 40.0, 12.0, 60.0, "Beverages", listOf("pani", "water")),
        Sample("Biscuits Pack", "packet", 80.0, 65.0, 10.0, 50.0, "Snacks", listOf("biscuit", "biskit")),
        Sample("Chips", "packet", 60.0, 45.0, 10.0, 40.0, "Snacks", listOf("chips", "crisps")),
        Sample("Shampoo", "bottle", 450.0, 380.0, 3.0, 12.0, "Personal Care", listOf("shampoo")),
        Sample("Soap Bar", "pcs", 90.0, 70.0, 10.0, 60.0, "Personal Care", listOf("sabun", "soap")),
        Sample("Toothpaste", "pcs", 220.0, 180.0, 5.0, 25.0, "Personal Care", listOf("toothpaste", "paste")),
        Sample("Notebook", "pcs", 120.0, 90.0, 5.0, 30.0, "Stationery", listOf("copy", "notebook")),
        Sample("Pen", "pcs", 30.0, 20.0, 10.0, 50.0, "Stationery", listOf("pen", "khari")),
        Sample("Cigarettes", "packet", 350.0, 320.0, 5.0, 20.0, "Tobacco", listOf("cigarette", "smoke")),
        Sample("Detergent", "packet", 280.0, 240.0, 4.0, 18.0, "Household", listOf("detergent", "surf")),
        Sample("Bread Loaf", "pcs", 100.0, 70.0, 10.0, 100.0, "Bakery", listOf("bread", "loaf")),
        Sample("Butter", "pack", 280.0, 240.0, 8.0, 100.0, "Dairy", listOf("butter")),
        Sample("Crackers Pack", "packet", 100.0, 75.0, 10.0, 100.0, "Snacks", listOf("crackers")),
        Sample("Dish Soap", "bottle", 220.0, 175.0, 5.0, 100.0, "Household", listOf("dish soap")),
        Sample("Frozen Peas", "pack", 180.0, 140.0, 5.0, 100.0, "Frozen", listOf("peas", "frozen peas")),
        Sample("Hand Wash", "bottle", 260.0, 210.0, 5.0, 100.0, "Personal Care", listOf("hand wash")),
        Sample("Juice Box", "box", 90.0, 65.0, 10.0, 100.0, "Beverages", listOf("juice")),
        Sample("Lentils", "kg", 300.0, 260.0, 5.0, 100.0, "Grocery", listOf("daal", "lentils")),
        Sample("Lighter", "pcs", 120.0, 80.0, 5.0, 100.0, "Tobacco", listOf("lighter")),
        Sample("Tomatoes", "kg", 160.0, 120.0, 5.0, 100.0, "Produce", listOf("tomato", "tomatoes")),
    )

    fun seedIfEmpty(repo: MunshiRepository) {
        if (repo.products.listProducts().isNotEmpty()) return

        for (name in categories) {
            repo.products.createCategory(name)
        }

        for (s in samples) {
            repo.products.createProduct(
                NewProduct(
                    name = s.name,
                    unit = s.unit,
                    sellingPrice = s.sellingPrice,
                    costPrice = s.costPrice,
                    lowStockThreshold = s.lowStockThreshold,
                    openingStock = s.openingStock,
                    categoryName = s.categoryName,
                    aliases = s.aliases,
                ),
            )
        }
    }
}
