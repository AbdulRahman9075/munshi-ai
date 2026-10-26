package com.munshi_ai.data.seed

import android.util.Log
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.NewCustomer
import com.munshi_ai.data.repository.RepoResult

object CustomerSeeder {
    private const val TAG = "CustomerSeeder"

    private val samples = listOf(
        NewCustomer(name = "Muhammad Aslam", phone = "0300-1234567", address = "Lahore"),
        NewCustomer(name = "Imran Khan", phone = "0321-9876543", address = "Karachi"),
        NewCustomer(name = "Bilal Ahmed", phone = "0333-4567890", address = "Islamabad"),
        NewCustomer(name = "Zainab Bibi", phone = "0345-1122334", address = "Rawalpindi"),
        NewCustomer(name = "Fatima Noor", phone = "0312-5566778", address = "Faisalabad"),
        NewCustomer(name = "Ahmed Raza", phone = "0301-2233445", address = "Multan"),
        NewCustomer(name = "Sana Tariq", phone = "0322-3344556", address = "Peshawar"),
        NewCustomer(name = "Usman Ali", phone = "0334-4455667", address = "Quetta"),
        NewCustomer(name = "Ayesha Malik", phone = "0346-5566778", address = "Sialkot"),
        NewCustomer(name = "Hassan Javed", phone = "0313-6677889", address = "Gujranwala"),
        NewCustomer(name = "Nadia Hussain", phone = "0302-7788990", address = "Hyderabad"),
        NewCustomer(name = "Kashif Mehmood", phone = "0323-8899001", address = "Bahawalpur"),
        NewCustomer(name = "Rabia Shah", phone = "0335-9900112", address = "Sargodha"),
        NewCustomer(name = "Tariq Mahmood", phone = "0347-1011123", address = "Sheikhupura"),
        NewCustomer(name = "Hina Asif", phone = "0314-2122234", address = "Larkana"),
        NewCustomer(name = "Saad Qureshi", phone = "0303-3233345", address = "Sukkur"),
        NewCustomer(name = "Mahnoor Fatima", phone = "0324-4344456", address = "Abbottabad"),
        NewCustomer(name = "Faisal Iqbal", phone = "0336-5455567", address = "Mardan"),
        NewCustomer(name = "Komal Riaz", phone = "0348-6566678", address = "Kasur"),
        NewCustomer(name = "Noman Akram", phone = "0315-7677789", address = "Okara"),
    )

    fun seedIfEmpty(repo: MunshiRepository) {
        if (repo.customers.listCustomers().isNotEmpty()) return
        for (customer in samples) {
            val result = repo.customers.createCustomer(customer)
            if (result is RepoResult.Failure) {
                Log.w(TAG, "Failed to seed customer ${customer.name}: ${result.error}")
            }
        }
    }
}