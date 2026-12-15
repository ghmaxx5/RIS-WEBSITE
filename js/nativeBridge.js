// RIS School App — Native Bridge (Android WorkManager + NotificationCompat + Capacitor 6)
// Seamlessly operates in both Web Browsers (Vercel) and Native Android Containers.

class NativeBridge {
  constructor() {
    this.isNative = false;
    this.plugins = {};
    this.hasNotificationPermission = false;
    this.permanentlyDenied = false;
    this.lastSyncEpochMs = 0;
    this.pendingDeepLink = null;
  }

  async init(appInstance) {
    this.app = appInstance;
    this.isNative =
      typeof window !== 'undefined' &&
      !!window.Capacitor &&
      window.Capacitor.isNativePlatform();

    console.log('[NativeBridge] Initializing... Native Platform:', this.isNative);

    if (this.isNative) {
      await this.initNativePlugins();
      this.setupHardwareBackButton();
      this.setupStatusBar();
      this.setupDeepLinking();
      this.setupAppLifecycle();
      await this.requestNotificationPermissions();
    } else {
      this.setupWebNotificationFallback();
    }

    this.setupNetworkMonitor();
  }

  async initNativePlugins() {
    try {
      if (window.Capacitor && window.Capacitor.Plugins) {
        this.plugins = window.Capacitor.Plugins;
        console.log('[NativeBridge] Native plugins loaded:', Object.keys(this.plugins));
      }
    } catch (e) {
      console.warn('[NativeBridge] Plugin loading exception:', e);
    }
  }

  async setupStatusBar() {
    try {
      const { StatusBar } = this.plugins;
      if (StatusBar) {
        await StatusBar.setBackgroundColor({ color: '#0f172a' });
        await StatusBar.setStyle({ style: 'DARK' });
        await StatusBar.setOverlaysWebView({ overlay: false });
      }
    } catch (e) {
      console.warn('[NativeBridge] StatusBar setup issue:', e);
    }
  }

  setupHardwareBackButton() {
    try {
      const { App } = this.plugins;
      if (!App) return;

      App.addListener('backButton', () => {
        // 1. Close open dropdowns / menus / modals / drawers first
        const notifDropdown = document.getElementById('notifications-dropdown');
        if (notifDropdown && !notifDropdown.classList.contains('hidden')) {
          notifDropdown.classList.add('hidden');
          return;
        }

        const mobileMenu = document.getElementById('mobile-nav-menu');
        if (mobileMenu && !mobileMenu.classList.contains('hidden')) {
          mobileMenu.classList.add('hidden');
          return;
        }

        const openOverlays = document.querySelectorAll('.fixed.inset-0:not(.hidden), #audit-log-drawer:not(.hidden)');
        if (openOverlays && openOverlays.length > 0) {
          openOverlays.forEach(el => el.classList.add('hidden'));
          return;
        }

        // 2. Navigate to dashboard if on sub-page
        if (this.app && this.app.currentPage && this.app.currentPage !== 'dashboard' && this.app.currentPage !== 'login') {
          window.router?.navigate('dashboard');
          return;
        }

        // 3. On dashboard or login, exit app cleanly
        App.exitApp();
      });
    } catch (e) {
      console.warn('[NativeBridge] Back button listener issue:', e);
    }
  }

  setupDeepLinking() {
    try {
      const { RisNative } = this.plugins;
      if (!RisNative) return;

      RisNative.addListener('deepLinkNavigate', payload => {
        if (payload?.targetPage) {
          this.routeToDeepLink(payload.targetPage);
        }
      });

      RisNative.checkPendingDeepLink()
        .then(res => {
          if (res?.targetPage) {
            this.routeToDeepLink(res.targetPage);
          }
        })
        .catch(() => {});
    } catch (e) {
      console.warn('[NativeBridge] Deep link setup issue:', e);
    }
  }

  routeToDeepLink(targetPage) {
    if (!targetPage) return;
    const user = window.store?.getCurrentUser();
    if (user && window.router) {
      window.router.navigate(targetPage);
      this.pendingDeepLink = null;
    } else {
      this.pendingDeepLink = targetPage;
    }
  }

  consumePendingDeepLinkAfterLogin() {
    if (this.pendingDeepLink && window.router) {
      const target = this.pendingDeepLink;
      this.pendingDeepLink = null;
      window.router.navigate(target);
      return true;
    }
    return false;
  }

  setupAppLifecycle() {
    try {
      const { App } = this.plugins;
      if (!App) return;

      App.addListener('appStateChange', async ({ isActive }) => {
        if (isActive) {
          await this.refreshStatus();
          if (window.store && window.db?.isConnected) {
            await window.store.syncNoticesOnce(window.db);
            await window.store.syncWithCloud(window.db);
          }
        }
      });
    } catch (e) {
      console.warn('[NativeBridge] Lifecycle listener issue:', e);
    }
  }

  async refreshStatus() {
    if (!this.isNative) return;
    try {
      const { RisNative, LocalNotifications } = this.plugins;
      if (RisNative) {
        const status = await RisNative.getStatus();
        this.hasNotificationPermission = !!status.notificationsAllowed;
        this.lastSyncEpochMs = status.lastSyncEpochMs || 0;
        return status;
      }
      if (LocalNotifications) {
        const perm = await LocalNotifications.checkPermissions();
        this.hasNotificationPermission = perm.display === 'granted';
      }
    } catch (e) {
      console.warn('[NativeBridge] Status refresh issue:', e);
    }
    return null;
  }

  async requestNotificationPermissions() {
    try {
      const { RisNative, LocalNotifications } = this.plugins;
      if (RisNative) {
        const result = await RisNative.requestNotificationPermission();
        this.hasNotificationPermission = !!result.granted;
        this.permanentlyDenied = !!result.permanentlyDenied;
        console.log('[NativeBridge] RisNative notification permission:', result);
        return result;
      }

      if (LocalNotifications) {
        const status = await LocalNotifications.requestPermissions();
        this.hasNotificationPermission = status.display === 'granted';
        return { granted: this.hasNotificationPermission };
      }
    } catch (e) {
      console.warn('[NativeBridge] Notification permission error:', e);
    }
    return { granted: false };
  }

  async openNotificationSettings() {
    try {
      const { RisNative } = this.plugins;
      if (RisNative) {
        await RisNative.openNotificationSettings();
        return true;
      }
    } catch (e) {
      console.warn('[NativeBridge] Could not open notification settings:', e);
    }
    return false;
  }

  setupWebNotificationFallback() {
    if ('Notification' in window) {
      this.hasNotificationPermission = Notification.permission === 'granted';
    }
  }

  async syncNoticeContext({ supabaseUrl, supabaseKey, userId, userRole, classId, hasSeeded, knownNoticeIds, deletedNoticeIds }) {
    if (!this.isNative || !this.plugins.RisNative) return;
    try {
      await this.plugins.RisNative.syncNoticeContext({
        supabaseUrl: supabaseUrl || '',
        supabaseKey: supabaseKey || '',
        userId: userId || '',
        userRole: userRole || '',
        classId: classId || '',
        hasSeeded: !!hasSeeded,
        knownNoticeIds: Array.isArray(knownNoticeIds) ? knownNoticeIds : [],
        deletedNoticeIds: Array.isArray(deletedNoticeIds) ? deletedNoticeIds : []
      });
    } catch (e) {
      console.warn('[NativeBridge] Context sync error:', e);
    }
  }

  async sendNativeNotification({ id, title, body, priority = 'normal', authorName = 'RIS Faculty', targetAudience = 'Whole School' }) {
    try {
      if (this.isNative && this.plugins.RisNative) {
        const res = await this.plugins.RisNative.showNoticeNotification({
          id: id || `notice-${Date.now()}`,
          title: title || 'RIS School Notice',
          body: body || '',
          priority,
          authorName,
          targetAudience
        });
        this.hasNotificationPermission = !!res.notificationsAllowed;
        return !!res.posted;
      }

      if (this.isNative && this.plugins.LocalNotifications) {
        await this.plugins.LocalNotifications.schedule({
          notifications: [
            {
              id: Math.floor(Math.random() * 2147483647),
              title: title || 'RIS School',
              body: body || '',
              ongoing: false,
              autoCancel: true
            }
          ]
        });
        return true;
      }

      if ('Notification' in window && Notification.permission === 'granted') {
        new Notification(title || 'RIS School', {
          body: body || '',
          icon: './assets/icon.png'
        });
        return true;
      }
    } catch (e) {
      console.warn('[NativeBridge] Notification dispatch error:', e);
    }
    return false;
  }

  async sendTestNotification() {
    if (this.isNative && !this.hasNotificationPermission) {
      const perm = await this.requestNotificationPermissions();
      if (!perm.granted) {
        if (perm.permanentlyDenied) {
          await this.openNotificationSettings();
        }
        return false;
      }
    } else if (!this.isNative && 'Notification' in window && Notification.permission === 'default') {
      const p = await Notification.requestPermission();
      this.hasNotificationPermission = p === 'granted';
    }

    return this.sendNativeNotification({
      id: `test-${Date.now()}`,
      title: '🔔 RIS School Alert Test',
      body: 'Notifications & sound are working properly in the notification shade!',
      priority: 'important',
      authorName: 'RIS School App',
      targetAudience: 'Device Check'
    });
  }

  async triggerHaptic(type = 'light') {
    try {
      if (this.isNative && this.plugins.Haptics) {
        const style = type === 'medium' ? 'MEDIUM' : (type === 'heavy' ? 'HEAVY' : 'LIGHT');
        await this.plugins.Haptics.impact({ style });
      } else if (navigator && navigator.vibrate) {
        navigator.vibrate(type === 'medium' ? 30 : 15);
      }
    } catch (e) {
      // Silent fail if haptics unsupported
    }
  }

  setupNetworkMonitor() {
    const handleReconnection = async () => {
      console.log('[NativeBridge] Network reconnected! Syncing database...');
      if (this.app && window.store && window.db) {
        await window.store.syncNoticesOnce(window.db);
        await window.store.syncWithCloud(window.db);
        if (this.app.showToast) {
          this.app.showToast('⚡ Back online: Database synced!', 'success');
        }
      }
    };

    window.addEventListener('online', handleReconnection);
    window.addEventListener('offline', () => {
      if (this.app && this.app.showToast) {
        this.app.showToast('📡 Offline mode active: Changes will sync when reconnected.', 'warning');
      }
    });

    try {
      if (this.isNative && this.plugins.Network) {
        this.plugins.Network.addListener('networkStatusChange', status => {
          if (status.connected) {
            handleReconnection();
          }
        });
      }
    } catch (e) {
      console.warn('[NativeBridge] Native network listener error:', e);
    }
  }
}

export const nativeBridge = new NativeBridge();
