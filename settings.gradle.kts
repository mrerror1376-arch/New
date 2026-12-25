pluginManagement {
    repositories { gradlePluginPortal(); google(); mavenCentral() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "sarmayehyar-new"
include(":core:domain", ":core:data", ":features:portfolio", ":features:markets", ":features:analytics", ":features:watchlist", ":features:alerts", ":features:moneyflow", ":features:fundamentals", ":features:marketcontext")
