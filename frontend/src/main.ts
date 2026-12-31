import { createApp } from 'vue'
// Self-hosted variable fonts (latin + latin-ext subsets cover Polish characters, N6/N7);
// the woff2 files are bundled by Vite, nothing is loaded from an external CDN.
import '@fontsource-variable/bricolage-grotesque'
import '@fontsource-variable/instrument-sans'
import './styles/tokens.css'
import App from './App.vue'
import { router } from './router'

createApp(App).use(router).mount('#app')
