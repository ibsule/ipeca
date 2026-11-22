import { createRoot } from 'react-dom/client';
import '@fontsource/dm-sans/400.css';
import '@fontsource/dm-sans/500.css';
import '@fontsource/dm-sans/600.css';
import '@fontsource/dm-sans/700.css';
import './styles.css';
import { initializeAuth } from './auth';
import { App } from './App';

const root = createRoot(document.getElementById('root')!);
root.render(<div className="boot" role="status">Opening IPECA…</div>);
initializeAuth()
  .then(() => root.render(<App />))
  .catch(() => root.render(
    <main className="boot"><h1>Sign-in service unavailable</h1>
      <p>Check that Keycloak is healthy, then reload the workbench.</p>
      <button onClick={() => window.location.reload()}>Try again</button>
    </main>,
  ));
