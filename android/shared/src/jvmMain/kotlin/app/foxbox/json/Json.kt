package app.foxbox.json

actual typealias JSONObject = org.json.JSONObject
actual typealias JSONArray = org.json.JSONArray

actual fun parseJson(text: String): JSONObject = org.json.JSONObject(text)
