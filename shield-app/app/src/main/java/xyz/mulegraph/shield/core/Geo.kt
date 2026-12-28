package xyz.mulegraph.shield.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** City centres used to compare where a card or ATM transaction happened (from the SMS text) with where the phone was. Offline, no geocoder. */
object Geo {
    data class City(val name: String, val lat: Double, val lon: Double, val aliases: List<String> = emptyList())

    val CITIES = listOf(
        City("Mumbai", 19.0760, 72.8777, listOf("Bombay", "Andheri", "Thane", "Navi Mumbai")),
        City("Delhi", 28.6139, 77.2090, listOf("New Delhi", "Connaught Place")),
        City("Noida", 28.5355, 77.3910),
        City("Gurugram", 28.4595, 77.0266, listOf("Gurgaon")),
        City("Bengaluru", 12.9716, 77.5946, listOf("Bangalore")),
        City("Hyderabad", 17.3850, 78.4867, listOf("Secunderabad")),
        City("Chennai", 13.0827, 80.2707, listOf("Madras")),
        City("Kolkata", 22.5726, 88.3639, listOf("Calcutta")),
        City("Pune", 18.5204, 73.8567),
        City("Ahmedabad", 23.0225, 72.5714),
        City("Surat", 21.1702, 72.8311),
        City("Vadodara", 22.3072, 73.1812, listOf("Baroda")),
        City("Jaipur", 26.9124, 75.7873),
        City("Lucknow", 26.8467, 80.9462),
        City("Kanpur", 26.4499, 80.3319),
        City("Nagpur", 21.1458, 79.0882),
        City("Indore", 22.7196, 75.8577),
        City("Bhopal", 23.2599, 77.4126),
        City("Patna", 25.5941, 85.1376),
        City("Ranchi", 23.3441, 85.3096),
        City("Bhubaneswar", 20.2961, 85.8245),
        City("Guwahati", 26.1445, 91.7362),
        City("Chandigarh", 30.7333, 76.7794),
        City("Amritsar", 31.6340, 74.8723),
        City("Dehradun", 30.3165, 78.0322),
        City("Varanasi", 25.3176, 82.9739),
        City("Kochi", 9.9312, 76.2673, listOf("Cochin", "Ernakulam")),
        City("Thiruvananthapuram", 8.5241, 76.9366, listOf("Trivandrum")),
        City("Coimbatore", 11.0168, 76.9558),
        City("Madurai", 9.9252, 78.1198),
        City("Mysuru", 12.2958, 76.6394, listOf("Mysore")),
        City("Mangaluru", 12.9141, 74.8560, listOf("Mangalore")),
        City("Visakhapatnam", 17.6868, 83.2185, listOf("Vizag")),
        City("Goa", 15.4909, 73.8278, listOf("Panaji", "Panjim", "Margao")),
    )

    private val index: List<Pair<Regex, City>> = CITIES.flatMap { c ->
        (listOf(c.name) + c.aliases).map { Regex("""(?i)\b${Regex.escape(it)}\b""") to c }
    }.sortedByDescending { it.first.pattern.length }   // "Navi Mumbai" before "Mumbai", "New Delhi" before "Delhi"

    fun find(text: String): City? = index.firstOrNull { it.first.containsMatchIn(text) }?.second

    fun byName(name: String): City? = CITIES.firstOrNull { it.name.equals(name, true) }

    fun nearest(lat: Double, lon: Double): Pair<City, Double> = CITIES.map { it to km(lat, lon, it.lat, it.lon) }.minBy { it.second }

    fun km(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}
