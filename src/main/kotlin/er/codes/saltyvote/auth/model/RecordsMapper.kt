package er.codes.saltyvote.auth.model

import er.codes.saltyvote.jooq.tables.records.UsersRecord

fun UsersRecord.toEntity() =
    UserEntity(
        id = this.uuid!!,
        email = this.email!!,
        username = this.username!!,
        admin = this.admin!!,
    )
