<template>
  <v-app>
    <!-- The app's name, and room for the current view's own actions. What
     - used to sit in a menu up here (party, stats, settings) has its own
     - tab now, MobileMoreView.vue. -->
    <!-- 64: it started at 44, and 56 still left the logo and the search
       - field cramped. The bar carries the current view's own actions too
       - (see the actions slot below), which need air above and below.
       -
       - No `density` prop either — Vuetify's compact density overrode the
       - height outright rather than adjusting it, leaving the bar at 41px
       - however large the number here said. -->
    <!-- Both bars step aside on Now Playing while the phone is on its
       - side: together they are a third of its height. Hidden rather than
       - removed, so the toolbar's dock target stays in the document. -->
    <v-app-bar :height="BAR_HEIGHT" color="chrome" class="mobile-app-bar" :model-value="!immersive">
      <!-- A touch target of its own, a step larger than the bar's buttons:
         - in the Android app a long-press here switches between this phone
         - and the paired desktop's remote (the desktop's remote page has the
         - same logo and gesture), and the badge says which one this is. -->
      <div
        class="mobile-app-bar__logo"
        @pointerdown="logoPress.down($event)"
        @pointermove="logoPress.move($event)"
        @pointerup="logoPress.up()"
        @pointercancel="logoPress.cancel()"
        @pointerleave="logoPress.cancel()"
        @contextmenu="logoPress.contextMenu($event)"
      >
        <v-icon icon="mdi-lighthouse-on" color="primary" size="28" class="beacon-glow" />
        <span v-if="canSwitchToDesktop" class="mobile-app-bar__logo-badge">
          <v-icon icon="mdi-cellphone" size="11" />
        </span>
      </div>
      <!-- The search field takes the name's place, the same field the
         - desktop keeps in its top bar. Now Playing keeps the name: its own
         - actions sit in this bar there, and it is not a page to search from. -->
      <v-app-bar-title v-if="onNowPlaying" class="mobile-app-bar__title">Beacon</v-app-bar-title>
      <mobile-top-bar-search v-else />
      <v-spacer v-if="onNowPlaying" />
      <!-- Where a view can hang its own actions instead of floating them
         - over its content. Now Playing is the one that does (see
         - NowPlayingView.vue's toolbar Teleport): its two buttons used to
         - sit in the top-right corner of the artwork, which only worked
         - while the artwork was small enough to leave a corner free. -->
      <span id="mobile-app-bar-actions" class="mobile-app-bar__actions" />
    </v-app-bar>

    <v-main>
      <router-view />
    </v-main>

    <!-- Registration order matters for Vuetify's app-layout stacking —
     - whichever `app` item mounts *first* lands at the true edge (bottom: 0
     - in Vuetify's own generateLayers(), see composables/layout.js), and
     - each one after that stacks further out. mobile-tab-bar has to come
     - first so it's the one actually touching the bottom edge/safe area,
     - with mobile-player-bar's mini strip docking above it — not the other
     - way around. Only shown off the Now Playing tab itself, where the full
     - transport controls already cover the same ground (see
     - MobileNowPlayingView.vue). -->
    <mobile-tab-bar :active="!immersive" />
    <mobile-player-bar v-if="!onNowPlaying" />
    <cast-takeover-confirm-dialog />
  </v-app>
</template>

<script lang="ts">
import MobileTabBar from '@/components/mobile/MobileTabBar.vue'
import MobilePlayerBar from '@/components/mobile/MobilePlayerBar.vue'
import MobileTopBarSearch from '@/components/mobile/MobileTopBarSearch.vue'
import CastTakeoverConfirmDialog from '@/components/connect/CastTakeoverConfirmDialog.vue'
import { phoneLandscapeMixin } from '@/composables/phoneLandscape'
import { LongPress } from '@/services/longPress'
import { canControlDesktop } from '@/services/platform'
import { usePlaybackStore } from '@/stores/playback'

/** Roughly how long iOS takes to animate a rotation; the reset is repeated
 * after it in case the offset is only applied at its end. */
const ROTATION_SETTLE_MS = 500

const BAR_HEIGHT = 64

export default {
  name: 'MobileLayout',
  components: {
    MobileTabBar,
    MobilePlayerBar,
    MobileTopBarSearch,
    CastTakeoverConfirmDialog,
  },
  mixins: [phoneLandscapeMixin],
  data() {
    return {
      BAR_HEIGHT,
      scrollResetTimer: null as ReturnType<typeof setTimeout> | null,
      logoPress: new LongPress(() => {
        if (canControlDesktop()) window.BeaconAndroid?.openDesktopRemote?.()
      }),
      /** Set while Now Playing was opened by turning the phone, so turning
       * it upright again goes back to where it was turned from. */
      openedByRotation: false,
    }
  },
  computed: {
    /** Only in the Android app, which owns both screens. */
    canSwitchToDesktop(): boolean {
      return canControlDesktop()
    },
    playbackStore() {
      return usePlaybackStore()
    },
    onNowPlaying() {
      return this.$route.name === 'm-now-playing'
    },
    /** Now Playing on a phone held sideways gets the whole screen. */
    immersive(): boolean {
      return this.onNowPlaying && this.phoneLandscape
    },
  },
  watch: {
    phoneLandscape(sideways: boolean) {
      if (sideways) this.openNowPlayingSideways()
      else this.returnFromNowPlaying()
    },
    onNowPlaying(open: boolean) {
      if (!open) this.openedByRotation = false
    },
  },
  // On <html> rather than in a scoped block: the rules below have to reach
  // the document itself, and only while this shell is the one on screen -
  // the desktop app scrolls its own pages normally.
  //
  // Before mount, not on it: children mount first, and a virtualized list
  // looks for its scrolling parent as it does - without the class, the
  // pane isn't one yet and the list attaches to the document, which never
  // scrolls here.
  beforeMount() {
    document.documentElement.classList.add('mobile-shell')
  },
  mounted() {
    window.addEventListener('resize', this.resetDocumentScroll)
  },
  beforeUnmount() {
    document.documentElement.classList.remove('mobile-shell')
    window.removeEventListener('resize', this.resetDocumentScroll)
    if (this.scrollResetTimer) clearTimeout(this.scrollResetTimer)
    this.logoPress.dispose()
  },
  methods: {
    /** A phone turned sideways anywhere in the app shows what is playing,
     * full screen. A touch screen only: a short desktop window matches the
     * same query without anything having turned. */
    openNowPlayingSideways(): void {
      if (this.onNowPlaying) return
      if (!this.playbackStore.currentSong && !this.playbackStore.radioStation) return
      if (!window.matchMedia('(pointer: coarse)').matches) return
      this.openedByRotation = true
      void this.$router.push({ name: 'm-now-playing' })
    },
    returnFromNowPlaying(): void {
      if (!this.openedByRotation || !this.onNowPlaying) return
      this.openedByRotation = false
      this.$router.back()
    },
    /** Installed to the home screen, iOS keeps the upright status bar's
     * 47px as the document's scroll offset after the phone turns, while
     * reporting scrollY 0 (measured on the phone: a tap's pageY was its
     * clientY - 47): the page was drawn that far down, and taps were
     * hit-tested 47px above the finger. The document never scrolls on its
     * own here (see the rules below), so nothing reset it - this does, once
     * the rotation has settled. Only a real iPhone shows it; no desktop
     * browser's emulation does. */
    resetDocumentScroll(): void {
      if (this.scrollResetTimer) clearTimeout(this.scrollResetTimer)
      requestAnimationFrame(() => window.scrollTo(0, 0))
      this.scrollResetTimer = setTimeout(() => window.scrollTo(0, 0), ROTATION_SETTLE_MS)
    },
  },
}
</script>

<style>
/* The page itself must not scroll on a phone; the content between the two
 * bars does.
 *
 * Every mobile view is a plain block that grows with its content, so the
 * document was the scroller - and the two bars hang off Vuetify's layout
 * with `position: fixed`, which iOS pins to the *layout* viewport rather
 * than to what is on screen. Installed as a PWA that came apart: reported
 * 2026-09-07 as the tab bar travelling up the screen while scrolling and
 * then staying in the middle of it.
 *
 * Nothing here is a workaround for that one browser - a shell with fixed
 * chrome and one scrolling pane between it is what this layout has always
 * meant, and the document scrolling underneath it was accidental. */
html.mobile-shell,
html.mobile-shell body {
  height: 100%;
  overflow: hidden;
}

/* Sticky headers clamp against the pane below, which already starts below
 * the app bar - offsetting them by its height again (the desktop's own
 * --v-layout-top) left a strip above them with rows scrolling through it.
 * See StickyFilter.vue. */
html.mobile-shell {
  --beacon-sticky-top: 0px;
}

/* dvh, with vh under it for engines that know neither: this box sits
 * *between* the bars rather than behind them, so it wants the viewport as
 * it currently is. Where a browser gets dvh wrong the bars stay put
 * regardless - only this pane is then a little too tall or short, which
 * costs a few pixels of scroll rather than the layout. */
html.mobile-shell .v-main {
  height: 100vh;
  height: 100dvh;
  overflow-y: auto;
  /* A flick that reaches the end of the list stays in the list instead of
   * pulling the page behind it. */
  overscroll-behavior: contain;
}
</style>

<style scoped>
.mobile-app-bar__logo {
  position: relative;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  margin-inline-start: 6px;
  margin-inline-end: 2px;
  /* A long-press target: no text selection or callout under the finger. */
  user-select: none;
  -webkit-touch-callout: none;
  touch-action: manipulation;
}

/* Which side of the switch this is: this phone here, the desktop on the
 * remote page. Small and quiet - a label, not a control. */
.mobile-app-bar__logo-badge {
  position: absolute;
  right: 6px;
  bottom: 6px;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: rgb(var(--v-theme-chrome));
  border: 1px solid var(--beacon-hairline);
  color: rgba(var(--v-theme-on-surface), 0.8);
}

.mobile-app-bar__actions {
  display: flex;
  align-items: center;
  /* The same air at the edge the menu button used to keep. */
  margin-inline-end: 4px;
}

.mobile-app-bar {
  border-bottom: 1px solid var(--beacon-hairline);
}

.mobile-app-bar__title {
  font-weight: 600;
  font-size: 0.95rem;
}

.beacon-glow {
  filter: drop-shadow(0 0 6px rgba(var(--v-theme-primary), 0.55));
}
</style>
