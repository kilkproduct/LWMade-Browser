package com.lwmade.browser

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.lwmade.browser.browser.FingerprintShield
import com.lwmade.browser.privacy.PrivacyConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The document-start fingerprint shield in a real WebView: canvas readbacks
 * are deterministically farbled per origin (changed, but stable across
 * repeated reads), and WebRTC never exposes private-address ICE candidates.
 */
class FingerprintShieldInstrumentedTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun evalOnMain(webView: WebView, script: String): String? {
        val latch = CountDownLatch(1)
        val result = AtomicReference<String?>()
        instrumentation.runOnMainSync {
            webView.evaluateJavascript(script) { value ->
                result.set(value)
                latch.countDown()
            }
        }
        latch.await(15, TimeUnit.SECONDS)
        val raw = result.get() ?: return null
        if (raw == "null") return null
        return runCatching { JSONArray("[$raw]").optString(0) }.getOrNull()
    }

    @Test
    fun canvasReadbackIsFarbleConsistentAndWebRtcHidesPrivateCandidates() {
        val context = ApplicationProvider.getApplicationContext<LwmadeApplication>()
        val pageLoaded = CountDownLatch(1)
        lateinit var webView: WebView
        instrumentation.runOnMainSync {
            webView = WebView(context).apply {
                settings.javaScriptEnabled = true
                FingerprintShield.registerIfEnabled(this, PrivacyConfig())
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        FingerprintShield.injectNow(view, PrivacyConfig())
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        pageLoaded.countDown()
                    }
                }
                loadUrl("https://example.com/")
            }
        }
        try {
            assertTrue("example.com should load", pageLoaded.await(60, TimeUnit.SECONDS))

            val canvasJson = evalOnMain(
                webView,
                """
                (function(){
                  var out = {};
                  try {
                    var c = document.createElement('canvas'); c.width = 8; c.height = 8;
                    var ctx = c.getContext('2d');
                    ctx.fillStyle = 'rgb(128,128,128)'; ctx.fillRect(0, 0, 8, 8);
                    var d1 = ctx.getImageData(0, 0, 8, 8).data;
                    var d2 = ctx.getImageData(0, 0, 8, 8).data;
                    var diff = 0, consistent = true;
                    for (var i = 0; i < d1.length; i++) {
                      if (d1[i] !== 128) { diff++; }
                      if (d1[i] !== d2[i]) { consistent = false; }
                    }
                    out.farbled = diff > 0;
                    out.consistent = consistent;
                    out.dataUrlConsistent = (c.toDataURL() === c.toDataURL());
                  } catch (e) { out.error = String(e); }
                  return JSON.stringify(out);
                })()
                """.trimIndent(),
            )
            val canvas = JSONObject(canvasJson ?: "{}")
            assertTrue("canvas error: ${canvas.optString("error")}", canvas.optBoolean("farbled"))
            assertTrue("farbling must be stable within a site", canvas.optBoolean("consistent"))
            assertTrue("toDataURL must be stable within a site", canvas.optBoolean("dataUrlConsistent"))

            val rtcJson = evalOnMain(
                webView,
                """
                (function(){
                  window.__lmRtc = { candidates: [], done: false, error: '', offerHasPrivate: false, candidatesHasPrivate: false, localDescHasPrivate: false, wrapped: false, blockedIce: -1, sanitizedIce: -1, candidateCount: -1, sample: '', rtcSeen: '', errCanvas: '', errWebgl: '', errRtc: '', stage: '', errOuter: '', rtcType: '', installed: false, ldPatched: '', ldFiltered: -1, localSample: '' };
                  var rePriv = /(^|\s)(10\.\d+\.\d+\.\d+|192\.168\.\d+\.\d+|172\.(1[6-9]|2\d|3[01])\.\d+\.\d+|169\.254\.\d+\.\d+)(\s|$)/;
                  try {
                    window.__lmRtc.wrapped = !!window.__lwmadeFpRtcPatched;
                    var pc = new RTCPeerConnection({ iceServers: [] });
                    pc.onicecandidate = function (e) {
                      if (e.candidate) { window.__lmRtc.candidates.push(e.candidate.candidate); }
                    };
                    pc.createDataChannel('probe');
                    pc.createOffer().then(function (o) {
                        window.__lmRtc.offerHasPrivate = rePriv.test(String(o.sdp || '').replace(/a=candidate:/g, ' '));
                        return pc.setLocalDescription(o);
                      })
                      .then(function () {
                        setTimeout(function () {
                          var priv = window.__lmRtc.candidates.some(function (c) { return rePriv.test(c); });
                          var sdp = (pc.localDescription && pc.localDescription.sdp) || '';
                          window.__lmRtc.candidatesHasPrivate = priv;
                          window.__lmRtc.localDescHasPrivate = rePriv.test(sdp.replace(/a=candidate:/g, ' '));
                          try {
                            var lns = sdp.split(/\r?\n/);
                            for (var li = 0; li < lns.length; li++) {
                              if (lns[li].indexOf('candidate') !== -1 && rePriv.test(lns[li].replace(/a=candidate:/g, ' '))) { window.__lmRtc.localSample = lns[li].slice(0, 140); break; }
                            }
                            if (!window.__lmRtc.localSample) {
                              for (var lj = 0; lj < lns.length; lj++) {
                                if (lns[lj].indexOf('candidate') !== -1) { window.__lmRtc.localSample = lns[lj].slice(0, 140); break; }
                              }
                            }
                          } catch (e) {}
                          window.__lmRtc.hasPrivate = priv || window.__lmRtc.localDescHasPrivate;
                          window.__lmRtc.blockedIce = window.__lwmadeFpBlockedIce || 0;
                          window.__lmRtc.sanitizedIce = window.__lwmadeFpSanitizedIce || 0;
                          window.__lmRtc.rtcSeen = window.__lwmadeFpRtcSeen || '';
                          window.__lmRtc.errCanvas = window.__lwmadeFpErrCanvas || '';
                          window.__lmRtc.errWebgl = window.__lwmadeFpErrWebgl || '';
                          window.__lmRtc.errRtc = window.__lwmadeFpErrRtc || '';
                          window.__lmRtc.stage = window.__lwmadeFpStage || '';
                          window.__lmRtc.errOuter = window.__lwmadeFpErrOuter || '';
                          window.__lmRtc.rtcType = typeof RTCPeerConnection;
                          window.__lmRtc.installed = !!window.__lwmadeFpInstalled;
                          window.__lmRtc.ldPatched = window.__lwmadeFpLdPatched || '';
                          window.__lmRtc.ldFiltered = window.__lwmadeFpLdFiltered || 0;
                          window.__lmRtc.candidateCount = window.__lmRtc.candidates.length;
                          window.__lmRtc.sample = (window.__lmRtc.candidates[0] || '').substring(0, 120);
                          window.__lmRtc.done = true;
                        }, 4000);
                      })
                      .catch(function (e) {
                        window.__lmRtc.error = String(e);
                        window.__lmRtc.done = true;
                      });
                  } catch (e) {
                    window.__lmRtc.error = String(e);
                    window.__lmRtc.done = true;
                  }
                  return 'started';
                })()
                """.trimIndent(),
            )
            assertTrue("rtc probe failed to start: $rtcJson", rtcJson != null)

            var done = false
            var hasPrivate = true
            var offerHasPrivate = true
            var candidatesHasPrivate = true
            var localDescHasPrivate = true
            var diagWrapped = false
            var diagBlockedIce = -1
            var diagSanitizedIce = -1
            var diagRtcSeen = ""
            var diagErr = ""
            var diagStage = ""
            var diagRtcType = ""
            var diagInstalled = false
            var diagLdPatched = ""
            var diagLdFiltered = -1
            var diagLocalSample = ""
            var diagCandidateCount = -1
            var diagSample = ""
            val deadline = System.currentTimeMillis() + 30_000
            while (!done && System.currentTimeMillis() < deadline) {
                Thread.sleep(500)
                val poll = evalOnMain(
                    webView,
                    "JSON.stringify({done: window.__lmRtc.done, hasPrivate: !!window.__lmRtc.hasPrivate, offerHasPrivate: !!window.__lmRtc.offerHasPrivate, candidatesHasPrivate: !!window.__lmRtc.candidatesHasPrivate, localDescHasPrivate: !!window.__lmRtc.localDescHasPrivate, wrapped: !!window.__lmRtc.wrapped, blockedIce: window.__lmRtc.blockedIce, sanitizedIce: window.__lmRtc.sanitizedIce, rtcSeen: window.__lmRtc.rtcSeen, errCanvas: window.__lmRtc.errCanvas, errWebgl: window.__lmRtc.errWebgl, errRtc: window.__lmRtc.errRtc, stage: window.__lmRtc.stage, errOuter: window.__lmRtc.errOuter, rtcType: window.__lmRtc.rtcType, installed: window.__lmRtc.installed, ldPatched: window.__lmRtc.ldPatched, ldFiltered: window.__lmRtc.ldFiltered, localSample: window.__lmRtc.localSample, candidateCount: window.__lmRtc.candidateCount, sample: window.__lmRtc.sample, error: window.__lmRtc.error || ''})",
                )
                val obj = JSONObject(poll ?: "{}")
                done = obj.optBoolean("done")
                hasPrivate = obj.optBoolean("hasPrivate", true)
                offerHasPrivate = obj.optBoolean("offerHasPrivate", true)
                candidatesHasPrivate = obj.optBoolean("candidatesHasPrivate", true)
                localDescHasPrivate = obj.optBoolean("localDescHasPrivate", true)
                diagWrapped = obj.optBoolean("wrapped")
                diagBlockedIce = obj.optInt("blockedIce", -1)
                diagSanitizedIce = obj.optInt("sanitizedIce", -1)
                diagRtcSeen = obj.optString("rtcSeen")
                diagErr = "canvas=" + obj.optString("errCanvas") + " webgl=" + obj.optString("errWebgl") + " rtc=" + obj.optString("errRtc") + " outer=" + obj.optString("errOuter")
                diagStage = obj.optString("stage")
                diagRtcType = obj.optString("rtcType")
                diagInstalled = obj.optBoolean("installed", false)
                diagLdPatched = obj.optString("ldPatched")
                diagLdFiltered = obj.optInt("ldFiltered", -1)
                diagLocalSample = obj.optString("localSample")
                diagCandidateCount = obj.optInt("candidateCount", -1)
                diagSample = obj.optString("sample")
                if (done) {
                    assertTrue("rtc error: ${obj.optString("error")}", obj.optString("error").isEmpty())
                }
            }
            assertTrue("rtc gathering should finish", done)
            assertFalse(
                "private ICE candidates must be filtered from icecandidate events " +
                    "(wrapped=$diagWrapped blockedIce=$diagBlockedIce sanitizedIce=$diagSanitizedIce rtcSeen=$diagRtcSeen stage=$diagStage rtcType=$diagRtcType installed=$diagInstalled ldPatched=$diagLdPatched err=$diagErr " +
                    "count=$diagCandidateCount sample=$diagSample)",
                candidatesHasPrivate,
            )
            assertFalse(
                "private ICE candidates must be filtered from localDescription SDP (ldPatched=$diagLdPatched wrapped=$diagWrapped sanitizedIce=$diagSanitizedIce ldFiltered=$diagLdFiltered sample=$diagLocalSample)",
                localDescHasPrivate,
            )
            assertFalse("private ICE candidates must be filtered", hasPrivate)
            assertFalse(
                "private ICE candidates must be filtered from createOffer() SDP",
                offerHasPrivate,
            )
        } finally {
            instrumentation.runOnMainSync { runCatching { webView.destroy() } }
        }
    }
}
