package cn.edu.cqupt.better.data

import org.json.JSONObject

internal data class SchoolIdentity(val unifyId: String, val studentNo: String) {
    init {
        require(unifyId.matches(Regex("[0-9]{7}")) && studentNo.matches(Regex("[0-9]{10}")))
    }
    override fun toString() = "SchoolIdentity(***)"
}

internal data class Account(
    val identity: SchoolIdentity?,
    val userId: String = "",
    val username: String = "",
    val email: String = "",
    val token: String = "",
) {
    val cloud get() = token.isNotEmpty()
    val studentNo get() = checkNotNull(identity).studentNo

    override fun toString() = "Account(cloud=$cloud, bound=${identity != null})"

    fun toJson() = jsonOf(
        "id" to userId, "username" to username, "email" to email,
        "studentNo" to identity?.studentNo.orEmpty(), "unifyId" to identity?.unifyId.orEmpty(),
        "bound" to (identity != null), "token" to token,
    )

    companion object {
        fun fromJson(data: JSONObject, token: String = data.text("token")): Account {
            val id = data.text("id")
            val identity = if (data.optBoolean("bound")) SchoolIdentity(data.text("unifyId"), data.text("studentNo")) else null
            if (token.isBlank()) require(identity != null && id.isEmpty())
            else require(id.isNotBlank())
            return Account(identity, id, data.text("username"), data.text("email"), token)
        }
    }
}

internal suspend fun CampusApi.exchange(ticket: String): Account {
    val reply = cloud("auth/exchange", "", jsonOf("ticket" to ticket))
    val token = reply.text("token")
    require(token.isNotEmpty())
    return Account.fromJson(reply.getJSONObject("user"), token)
}

internal suspend fun CampusApi.me(account: Account): Account {
    val user = cloud("user/me", account.token).getJSONObject("user")
    return Account.fromJson(user, account.token)
}

internal suspend fun CampusApi.authenticate(identity: SchoolIdentity, existing: Account?): Account {
    verifySchoolIdentity(identity)
    if (existing == null) return Account(identity)
    val reply = cloud("user/bind", existing.token, jsonOf("studentNo" to identity.studentNo, "unifyId" to identity.unifyId))
    return Account.fromJson(reply.getJSONObject("user"), existing.token).also {
        require(it.identity == identity && it.userId == existing.userId)
    }
}

internal suspend fun CampusApi.rename(account: Account, name: String): Account {
    require(name.isNotBlank() && name.characters() <= 24)
    val user = cloud("user/profile", account.token, jsonOf("username" to name)).getJSONObject("user")
    return Account.fromJson(user, account.token).also {
        require(it.identity == account.identity && it.userId == account.userId)
    }
}
