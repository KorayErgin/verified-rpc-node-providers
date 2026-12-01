import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, setAccessToken } from './api';

describe('api client', () => {
  afterEach(() => {
    setAccessToken(null);
    vi.unstubAllGlobals();
  });

  it('attaches bearer token and parses json', async () => {
    setAccessToken('tok-1');
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({ id: 7 }),
    });
    vi.stubGlobal('fetch', fetchMock);

    await expect(api<{ id: number }>('/api/v1/providers')).resolves.toEqual({ id: 7 });
    expect(fetchMock).toHaveBeenCalledWith('/api/v1/providers', expect.objectContaining({
      headers: expect.objectContaining({ Authorization: 'Bearer tok-1' }),
    }));
  });

  it('surfaces non-ok response text', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: false,
      status: 400,
      text: async () => 'operatorKey is required',
    }));
    await expect(api('/api/v1/providers', { method: 'POST', body: '{}' }))
      .rejects.toThrow('operatorKey is required');
  });
});
