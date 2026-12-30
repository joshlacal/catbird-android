package blue.catbird.data.prefs.model

data class InterestTag(
    val id: String,
    val label: String,
    val emoji: String,
)

object InterestCatalog {
    val CANONICAL_TAGS: List<InterestTag> =
        listOf(
            InterestTag("animals", "Animals", "🐾"),
            InterestTag("art", "Art", "🎨"),
            InterestTag("books", "Books", "📚"),
            InterestTag("comedy", "Comedy", "😂"),
            InterestTag("comics", "Comics", "🦸"),
            InterestTag("culture", "Culture", "🎭"),
            InterestTag("dev", "Software Dev", "👨‍💻"),
            InterestTag("education", "Education", "🎓"),
            InterestTag("finance", "Finance", "💰"),
            InterestTag("food", "Food", "🍳"),
            InterestTag("gaming", "Video Games", "🎮"),
            InterestTag("journalism", "Journalism", "🗞️"),
            InterestTag("movies", "Movies", "🎬"),
            InterestTag("music", "Music", "🎵"),
            InterestTag("nature", "Nature", "🌿"),
            InterestTag("news", "News", "📰"),
            InterestTag("pets", "Pets", "🐶"),
            InterestTag("photography", "Photography", "📷"),
            InterestTag("politics", "Politics", "🏛️"),
            InterestTag("science", "Science", "🔬"),
            InterestTag("sports", "Sports", "⚽"),
            InterestTag("tech", "Tech", "💻"),
            InterestTag("tv", "TV", "📺"),
            InterestTag("writers", "Writers", "✍️"),
        )

    val CANONICAL_TAG_IDS: Set<String> = CANONICAL_TAGS.mapTo(linkedSetOf()) { it.id }

    fun findById(id: String): InterestTag? = CANONICAL_TAGS.firstOrNull { it.id == id }
}
