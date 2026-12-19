package app.grappin.adult

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/*
 * The "video only" mode of the section's browser, as plain Kotlin with no web class: the one script the browser injects (a fixed constant,
 * reviewed here, with no remote part), the states of the mode, the order of the back key, the rules that lead in, and what the lifecycle
 * does to a playing video. The browser's own classes only apply these answers.
 */

/** The scripts the browser evaluates in the page, and nothing else is ever evaluated. Fixed text: nothing of the page or of the person is put into it. */
object AdultVideoScript {
    /** The cap the tests hold the scripts to (a reviewable size). */
    const val MAX_CHARS = 5200

    private val STYLE = listOf(
        "html.gv-on,html.gv-on body{background:#000!important;margin:0!important;padding:0!important;overflow:hidden!important}",
        "html.gv-on .gv-chain{position:static!important;transform:none!important;filter:none!important;contain:none!important;will-change:auto!important;perspective:none!important;overflow:visible!important;background:#000!important;border:0!important;padding:0!important;margin:0!important;opacity:1!important;visibility:visible!important}",
        "html.gv-on .gv-chain>:not(.gv-chain):not(.gv-video){display:none!important}",
        "html.gv-on iframe.gv-chain{position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;z-index:2147483646!important}",
        "html.gv-on video.gv-video{position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;object-fit:contain!important;background:#000!important;z-index:2147483647!important;transform:none!important;opacity:1!important;visibility:visible!important;display:block!important}",
    ).joinToString("")

    /**
     * Video only. Finds the largest visible video (by area; also in a frame of the same site when the page lets it be reached), marks it and
     * its ancestors, hides every other element (any fixed or absolute layer that is not in that chain goes with them), makes the video fill
     * the screen on black with its own controls, and keeps doing so when the page changes (a debounced observer of added elements, and the
     * metadata event). It never starts the video. Returns 1 when a video with its metadata is there, else 0. Safe to call again and again.
     */
    val ON: String = (
        "(function(){var W=window,D=document,S=W.__gv||(W.__gv={on:false,o:null,t:0,v:null,cv:true,c:null,d:[],l:false});" +
            "var CSS='" + STYLE + "';" +
            "function area(v){try{var w=v.ownerDocument.defaultView,s=w.getComputedStyle(v);if(s.display==='none'||s.visibility==='hidden')return 0;var r=v.getBoundingClientRect();return r.width*r.height}catch(e){return 0}}" +
            "function vids(doc,out,n){try{var a=doc.querySelectorAll('video');for(var i=0;i<a.length;i++)out.push(a[i]);if(n<3){var f=doc.querySelectorAll('iframe');for(var j=0;j<f.length;j++){var x=f[j].contentDocument;if(x)vids(x,out,n+1)}}}catch(e){}return out}" +
            "function ens(doc){try{if(!doc.getElementById('gv-style')){var s=doc.createElement('style');s.id='gv-style';s.textContent=CSS;(doc.head||doc.documentElement).appendChild(s)}doc.documentElement.classList.add('gv-on');if(S.d.indexOf(doc)<0)S.d.push(doc)}catch(e){}}" +
            "function clear(){var c=S.c;if(c){for(var i=0;i<c.length;i++){try{c[i].classList.remove('gv-chain','gv-video')}catch(e){}}}S.c=null;if(S.v){try{S.v.controls=S.cv}catch(e){}}}" +
            "function chain(v){var n=v,seen=[v];S.c=seen;v.classList.add('gv-video');for(var k=0;k<200;k++){var p=n.parentElement;if(!p){var fe=null;try{fe=n.ownerDocument.defaultView.frameElement}catch(e){}if(!fe)break;p=fe}seen.push(p);p.classList.add('gv-chain');if(p===p.ownerDocument.documentElement)ens(p.ownerDocument);n=p}}" +
            "function run(){if(!S.on)return 0;var v=S.v;if(!(v&&v.isConnected&&area(v)>0)){var a=vids(D,[],0),b=null,m=0;for(var i=0;i<a.length;i++){var s=area(a[i]);if(s>m){m=s;b=a[i]}}v=b}" +
            "if(!v){clear();S.v=null;return 0}if(v!==S.v||!S.c){clear();S.v=v;S.cv=v.controls;try{chain(v)}catch(e){clear();S.v=null;return 0}}v.controls=true;v.autoplay=false;return v.readyState>=1?1:0}" +
            "function arm(){if(!S.o){S.o=new MutationObserver(function(){if(S.t)return;S.t=W.setTimeout(function(){S.t=0;run()},250)});S.o.observe(D.documentElement,{childList:true,subtree:true})}" +
            "if(!S.l){S.l=true;D.addEventListener('loadedmetadata',function(){if(S.on)run()},true)}}" +
            "S.on=true;try{arm()}catch(e){}try{return run()}catch(e){return 0}})()"
        )

    /** Back to the full page: the styles stop applying, the video gets its own controls setting back, the observer ends. Returns 0. */
    val OFF: String = (
        "(function(){var S=window.__gv;if(!S)return 0;S.on=false;try{if(S.t){window.clearTimeout(S.t);S.t=0}if(S.o){S.o.disconnect();S.o=null}}catch(e){S.o=null}" +
            "if(S.c){for(var i=0;i<S.c.length;i++){try{S.c[i].classList.remove('gv-chain','gv-video')}catch(e){}}S.c=null}" +
            "for(var j=0;j<S.d.length;j++){try{S.d[j].documentElement.classList.remove('gv-on')}catch(e){}}S.d=[];" +
            "try{if(S.v)S.v.controls=S.cv}catch(e){}return 0})()"
        )

    /** Pauses every video and sound of the page and of the frames of the same site that can be reached. Returns 0. */
    val PAUSE: String = (
        "(function(){function p(doc,n){try{var a=doc.querySelectorAll('video,audio');for(var i=0;i<a.length;i++)a[i].pause();" +
            "if(n<3){var f=doc.querySelectorAll('iframe');for(var j=0;j<f.length;j++){var x=f[j].contentDocument;if(x)p(x,n+1)}}}catch(e){}}p(document,0);return 0})()"
        )

    val all: List<String> get() = listOf(ON, OFF, PAUSE)

    /** What a script's result string means for [ON]: a number 1. */
    fun found(result: String?): Boolean = result?.trim()?.trim('"') == "1"
}

/** The two looks of a browser opened for a video. */
enum class AdultViewMode { FULL, VIDEO }

/** What the video-only state is, as plain data. [since] is the time (ms) the person asked for the video only. */
data class AdultVideoUi(
    val mode: AdultViewMode = AdultViewMode.FULL,
    val found: Boolean = false,
    val fullscreen: Boolean = false,
    val since: Long = 0L,
    val noVideo: Boolean = false,
)

/** What the back key does, first match wins. */
enum class AdultBack { EXIT_FULLSCREEN, TO_FULL_PAGE, PAGE_HISTORY, CLOSE }

/**
 * The states of a browser opened for a video. It starts as the full page (the person passes what the site asks); "Done" (the explicit
 * trigger) or the top-bar switch shows only the video; the switch goes back. Nothing switches by itself.
 */
object AdultVideoFlow {
    const val NO_VIDEO_AFTER_MS = 15_000L

    fun start() = AdultVideoUi()

    /** The bottom button, or the switch toward "Video only". Returns the same state when already there. */
    fun showVideo(s: AdultVideoUi, nowMs: Long): AdultVideoUi =
        if (s.mode == AdultViewMode.VIDEO) s else s.copy(mode = AdultViewMode.VIDEO, found = false, noVideo = false, since = nowMs)

    fun showFullPage(s: AdultVideoUi): AdultVideoUi =
        if (s.mode == AdultViewMode.FULL) s else s.copy(mode = AdultViewMode.FULL, found = false, noVideo = false, fullscreen = false)

    fun toggle(s: AdultVideoUi, nowMs: Long): AdultVideoUi = if (s.mode == AdultViewMode.VIDEO) showFullPage(s) else showVideo(s, nowMs)

    /** The answer of the script: once found, it stays found for this stay in the mode and the message is gone. */
    fun onProbe(s: AdultVideoUi, found: Boolean): AdultVideoUi =
        if (s.mode != AdultViewMode.VIDEO || !found || s.found) s else s.copy(found = true, noVideo = false)

    fun onFullscreen(s: AdultVideoUi, on: Boolean): AdultVideoUi = if (s.fullscreen == on) s else s.copy(fullscreen = on)

    /** True when the message "no video found" is shown: in video only, 15 s after the asking, nothing found. */
    fun noVideoDue(s: AdultVideoUi, nowMs: Long): Boolean =
        s.mode == AdultViewMode.VIDEO && !s.found && !s.fullscreen && nowMs - s.since >= NO_VIDEO_AFTER_MS

    /** The timer of the message: after the 15 s, if the mode is still waiting for a video, [show] is called. Cancelled with its scope. */
    suspend fun waitForVideo(isFound: () -> Boolean, show: () -> Unit) {
        delay(NO_VIDEO_AFTER_MS)
        if (!isFound()) show()
    }

    fun onNoVideo(s: AdultVideoUi): AdultVideoUi = if (s.mode == AdultViewMode.VIDEO && !s.found) s.copy(noVideo = true) else s

    fun back(s: AdultVideoUi, historyCanGoBack: Boolean): AdultBack = when {
        s.fullscreen -> AdultBack.EXIT_FULLSCREEN
        s.mode == AdultViewMode.VIDEO -> AdultBack.TO_FULL_PAGE
        historyCanGoBack -> AdultBack.PAGE_HISTORY
        else -> AdultBack.CLOSE
    }
}

/** What the browser does to a page that may be playing, at each moment of the screen's life. */
enum class AdultVideoStep { PAUSE_VIDEO, FREEZE_VIEW, THAW_VIEW, RELEASE_TIMERS, NONE }

object AdultVideoLifecycle {
    /** Leaving the screen's visible part (the other app, the lock of the phone): pause the video, freeze the view and its timers. Never a sound in the background. */
    fun on(event: Lifecycle.Event): List<AdultVideoStep> = when (event) {
        Lifecycle.Event.ON_STOP -> listOf(AdultVideoStep.PAUSE_VIDEO, AdultVideoStep.FREEZE_VIEW)
        // The view thaws, but the video stays paused: nothing starts by itself.
        Lifecycle.Event.ON_START -> listOf(AdultVideoStep.THAW_VIEW)
        else -> listOf(AdultVideoStep.NONE)
    }

    /**
     * The browser closes (the person, the lock, the end of the activity): pause first, then the view goes. The timers of the web engine are
     * shared by every window of the process, so they are always set going again at the end (the accounts' window uses them too).
     */
    fun onClose(): List<AdultVideoStep> = listOf(AdultVideoStep.PAUSE_VIDEO, AdultVideoStep.FREEZE_VIEW, AdultVideoStep.RELEASE_TIMERS)
}

/** The ways into the video-only mode. */
object AdultWatch {
    /** The button "Watch in Grappin browser" is shown for a failure of the page step ('P': the site's page was refused), and only with a site to open. */
    fun offered(info: AdultFailureInfo?, site: AdultSite?): Boolean = info != null && site != null && info.stage == 'P'

    /** The page the video-only browser starts on: the video's own https page of the site, never the home page and never another site. Null otherwise. */
    fun startUrl(site: AdultSite?, pageUrl: String?): String? {
        if (site == null || pageUrl.isNullOrBlank()) return null
        val u = pageUrl.toHttpUrlOrNull() ?: return null
        return if (u.isHttps && u.port == 443 && site.ownsHost(u.host) && u.encodedPath.length > 1) u.toString() else null
    }
}
