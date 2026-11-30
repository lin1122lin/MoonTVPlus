import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';

import LoginPage from './page';

const mockParams = new URLSearchParams();
jest.mock('next/navigation', () => ({
  useRouter: () => ({ push: jest.fn() }),
  useSearchParams: () => mockParams,
}));
jest.mock('@/components/SiteProvider', () => ({ useSite: () => ({ siteName: 'LinTVPlus' }) }));
jest.mock('@/components/ThemeToggle', () => ({ ThemeToggle: () => null }));
jest.mock('@/lib/version_check', () => ({
  checkForUpdates: () => Promise.resolve('none'),
  UpdateStatus: { NO_UPDATE: 'none', HAS_UPDATE: 'new', FETCH_FAILED: 'error' },
}));

const originalLocation = window.location;
const originalFetch = global.fetch;
const replace = jest.fn();

beforeEach(() => {
  mockParams.delete('redirect');
  localStorage.clear();
  (window as any).RUNTIME_CONFIG = { STORAGE_TYPE: 'redis' };
  Object.defineProperty(window, 'location', {
    configurable: true, value: { ...originalLocation, replace },
  });
  replace.mockReset();
  global.fetch = jest.fn();
});

afterEach(() => {
  jest.restoreAllMocks();
  jest.useRealTimers();
  global.fetch = originalFetch;
  Object.defineProperty(window, 'location', { configurable: true, value: originalLocation });
});

async function fillForm() {
  await act(async () => { render(<LoginPage />); });
  fireEvent.change(screen.getByLabelText('用户名'), { target: { value: 'test-user' } });
  fireEvent.change(screen.getByLabelText('密码'), { target: { value: 'test-password' } });
}

it('releases the login button after a stalled request without retrying automatically', async () => {
  jest.useFakeTimers();
  (global.fetch as jest.Mock).mockImplementation((_, options: RequestInit) => new Promise((_, reject) => {
    options.signal!.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
  }));
  await fillForm();
  fireEvent.click(screen.getByRole('button', { name: '登录' }));
  expect(screen.getByRole('button', { name: '登录中...' })).toBeDisabled();
  await act(async () => { jest.advanceTimersByTime(20_000); });
  expect(screen.getByText('登录请求超时，请检查网络后重试')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '登录' })).toBeEnabled();
  expect(global.fetch).toHaveBeenCalledTimes(1);
});

it('preserves the actual server login error', async () => {
  (global.fetch as jest.Mock).mockResolvedValue({ ok: false, status: 401, json: async () => ({ error: '用户被封禁' }) });
  await fillForm();
  fireEvent.click(screen.getByRole('button', { name: '登录' }));
  expect(await screen.findByText('用户被封禁')).toBeInTheDocument();
  expect(replace).not.toHaveBeenCalled();
});

it('does not let unavailable remembered-credential storage block successful login', async () => {
  jest.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('unavailable'); });
  jest.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('full'); });
  (global.fetch as jest.Mock).mockResolvedValue({ ok: true });
  await fillForm();
  fireEvent.click(screen.getByLabelText('记住密码'));
  fireEvent.click(screen.getByRole('button', { name: '登录' }));
  await waitFor(() => expect(replace).toHaveBeenCalledWith('/'));
  expect(global.fetch).toHaveBeenCalledWith('/api/login', expect.objectContaining({
    method: 'POST', credentials: 'same-origin', cache: 'no-store', signal: expect.any(AbortSignal),
  }));
});

it.each([
  ['/downloads?tab=cache', '/downloads?tab=cache'],
  ['https://outside.example/', '/'],
  ['//outside.example/', '/'],
  ['javascript:alert(1)', '/'],
])('validates the post-login destination %s', async (redirect, expected) => {
  mockParams.set('redirect', redirect);
  (global.fetch as jest.Mock).mockResolvedValue({ ok: true });
  await fillForm();
  fireEvent.click(screen.getByRole('button', { name: '登录' }));
  await waitFor(() => expect(replace).toHaveBeenCalledWith(expected));
});
