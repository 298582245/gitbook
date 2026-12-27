package cn.wqwlkj.gitbook.ui

import cn.wqwlkj.gitbook.data.Issue
import cn.wqwlkj.gitbook.data.Project

/** 导航路由，对应 iOS 的 Screen / Creator / RepositoryScreen / ThreadScreen 值栈。 */
sealed interface Route {
    data class Detail(val project: Project) : Route
    data class Author(val author: cn.wqwlkj.gitbook.data.Account, val project: Project?) : Route
    data class Collection(val kind: String) : Route
    data object FollowingList : Route
    data class Repo(val project: Project, val mode: String) : Route
    data class RepoFile(val project: Project, val file: cn.wqwlkj.gitbook.data.RepoFile, val branch: String? = null) : Route
    data class Thread(val project: Project, val issue: Issue) : Route
    data class IssuesHub(val project: Project) : Route
    data class PullRequest(val project: Project, val number: Int) : Route
    data class Releases(val project: Project) : Route
    data class ReleaseDetail(val project: Project, val tag: String) : Route
    data class CommitDetail(val project: Project, val sha: String, val message: String) : Route
    data object Account : Route
    data object Downloads : Route
    data object Notifications : Route
    data object Watches : Route
    data class Search(val initial: String) : Route
    data object Channels : Route
    data object Preferences : Route
    data object Cache : Route
    data object Privacy : Route
}
