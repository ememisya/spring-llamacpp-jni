import { mount, flushPromises } from '@vue/test-utils'
import { afterEach, expect, it, vi } from 'vitest'
import ProfilePicture from '@/components/layout/ProfilePicture.vue'

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

async function choose(file: File) {
  const wrapper = mount(ProfilePicture, {
    props: { label: 'Your picture', icon: 'mdi-account' },
  })
  const input = wrapper.get('input')
  Object.defineProperty(input.element, 'files', { value: [file] })
  await input.trigger('change')
  await flushPromises()
  return wrapper
}

it.each([
  new File(['bad'], 'file.gif', { type: 'image/gif' }),
  new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'big.png', {
    type: 'image/png',
  }),
])(
  'rejects unsupported or oversized portraits before decoding',
  async (file) => {
    const wrapper = await choose(file)
    expect(wrapper.get('[role="alert"]').text()).toContain('5 MB')
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    wrapper.unmount()
  },
)

it('center crops a portrait into a small JPEG, releases its object URL and supports removal', async () => {
  const picture = 'data:image/jpeg;base64,AQ=='
  vi.stubGlobal(
    'Image',
    class {
      naturalWidth = 300
      naturalHeight = 200
      decode = vi.fn().mockResolvedValue(undefined)
    },
  )
  const drawImage = vi.fn()
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue({
    drawImage,
    fillRect: vi.fn(),
  } as unknown as CanvasRenderingContext2D)
  const encode = vi
    .spyOn(HTMLCanvasElement.prototype, 'toDataURL')
    .mockReturnValue(picture)
  vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:avatar')
  const revoke = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})
  const wrapper = await choose(
    new File(['synthetic'], 'test.webp', { type: 'image/webp' }),
  )
  expect(drawImage).toHaveBeenCalledWith(
    expect.anything(),
    50,
    0,
    200,
    200,
    0,
    0,
    128,
    128,
  )
  expect(encode).toHaveBeenCalledWith('image/jpeg', 0.85)
  expect(revoke).toHaveBeenCalledWith('blob:avatar')
  expect(wrapper.emitted('update:modelValue')).toEqual([[picture]])
  await wrapper.setProps({ modelValue: picture })
  expect(wrapper.get('img').attributes('src')).toBe(picture)
  await wrapper.get('button[aria-label]').trigger('click')
  expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([undefined])
  wrapper.unmount()
})
