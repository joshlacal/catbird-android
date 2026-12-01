package blue.catbird.mls

import java.io.IOException

/**
 * A local encrypted-chat wipe ran to the end but could not remove everything.
 *
 * The wipe destroys the account's wrapped keys before it touches the database files, so a
 * file named in [leftovers] is ciphertext without a key. It is still on the device, and the
 * caller must not report the wipe as complete.
 */
class AccountPurgeIncompleteException(val leftovers: List<String>) : IOException(
    "Local encrypted chat wipe left ${leftovers.size} item(s) behind: ${leftovers.joinToString(", ")}",
)
