fn main() {
    let mut gfx_window = gfx_runtime::GfxWindow::open("gfx_basic", 1152, 648);
    let number = 10i32;
    let gfx_start_time = std::time::Instant::now();

    loop {
        gfx_window.clear_background(gfx_runtime::DARKBLUE);

        if gfx_start_time.elapsed() >= std::time::Duration::from_millis(1250) {
            println!("{}", number);
            break;
        }

        if !gfx_window.next_frame() {
            return;
        }
    }
}

/// Window and renderer behind `gfx_main` (winit + wgpu, Vulkan only)
mod gfx_runtime {
    use std::{sync::Arc, time::Duration};

    use wgpu::{CurrentSurfaceTexture, TextureFormat};
    use winit::{
        application::ApplicationHandler,
        dpi::PhysicalSize,
        event::WindowEvent,
        event_loop::{ActiveEventLoop, EventLoop},
        platform::pump_events::EventLoopExtPumpEvents,
        window::{Window, WindowId},
    };

    pub const DARKBLUE: wgpu::Color = wgpu::Color {
        r: 0.00,
        g: 0.32,
        b: 0.67,
        a: 1.00,
    };

    /// How long to wait for events when there is no frame to pace the loop
    const IDLE_WAIT: Duration = Duration::from_millis(16);

    // Fields drop in order: the surface and the window go before the event loop
    pub struct GfxWindow {
        gfx: Gfx,
        app: App,
        event_loop: EventLoop<()>,
        background: wgpu::Color,
    }

    impl GfxWindow {
        pub fn open(title: &'static str, width: u32, height: u32) -> Self {
            let mut event_loop = EventLoop::new().expect("failed to create event loop");
            let mut app = App {
                title,
                size: PhysicalSize::new(width, height),
                window: None,
                resized: None,
                closed: false,
            };
            while app.window.is_none() {
                event_loop.pump_app_events(Some(IDLE_WAIT), &mut app);
            }
            let window = app.window.clone().expect("window was just created");
            let gfx = pollster::block_on(Gfx::new(&event_loop, window));
            Self {
                gfx,
                app,
                event_loop,
                background: wgpu::Color::BLACK,
            }
        }

        pub fn clear_background(&mut self, color: wgpu::Color) {
            self.background = color;
        }

        /// Presents the frame and handles window events; false once the user closed the window
        pub fn next_frame(&mut self) -> bool {
            let presented = self.gfx.render(self.background);
            let timeout = if presented { Duration::ZERO } else { IDLE_WAIT };
            self.event_loop
                .pump_app_events(Some(timeout), &mut self.app);
            if let Some(size) = self.app.resized.take() {
                self.gfx.resize(size);
            }
            !self.app.closed
        }
    }

    struct App {
        title: &'static str,
        size: PhysicalSize<u32>,
        window: Option<Arc<Window>>,
        resized: Option<PhysicalSize<u32>>,
        closed: bool,
    }

    impl ApplicationHandler for App {
        fn resumed(&mut self, event_loop: &ActiveEventLoop) {
            if self.window.is_some() {
                return;
            }
            let attributes = Window::default_attributes()
                .with_title(self.title)
                .with_inner_size(self.size)
                .with_resizable(false)
                // Some window managers ignore `with_resizable(false)`, so pin the size too
                .with_min_inner_size(self.size)
                .with_max_inner_size(self.size);
            let window = event_loop
                .create_window(attributes)
                .expect("failed to create window");
            self.window = Some(Arc::new(window));
        }

        fn window_event(&mut self, _: &ActiveEventLoop, _: WindowId, event: WindowEvent) {
            match event {
                WindowEvent::CloseRequested => self.closed = true,
                WindowEvent::Resized(size) => self.resized = Some(size),
                _ => {}
            }
        }
    }

    struct Gfx {
        surface: wgpu::Surface<'static>,
        config: wgpu::SurfaceConfiguration,
        device: wgpu::Device,
        queue: wgpu::Queue,
        instance: wgpu::Instance,
        window: Arc<Window>,
    }

    impl Gfx {
        async fn new(event_loop: &EventLoop<()>, window: Arc<Window>) -> Self {
            let mut descriptor = wgpu::InstanceDescriptor::new_with_display_handle(Box::new(
                event_loop.owned_display_handle(),
            ));
            descriptor.backends = wgpu::Backends::VULKAN;
            let instance = wgpu::Instance::new(descriptor);

            let surface = instance
                .create_surface(window.clone())
                .expect("failed to create Vulkan surface");
            let adapter = instance
                .request_adapter(&wgpu::RequestAdapterOptions {
                    compatible_surface: Some(&surface),
                    ..Default::default()
                })
                .await
                .expect("no Vulkan adapter can present to this window");
            let (device, queue) = adapter
                .request_device(&wgpu::DeviceDescriptor::default())
                .await
                .expect("failed to create Vulkan device");

            let size = window.inner_size();
            let mut config = surface
                .get_default_config(&adapter, size.width.max(1), size.height.max(1))
                .expect("surface is not supported by the adapter");
            // Not an sRGB format: colors are written to the screen as they are
            config.format = surface
                .get_capabilities(&adapter)
                .formats
                .into_iter()
                .find(|f| matches!(f, TextureFormat::Bgra8Unorm | TextureFormat::Rgba8Unorm))
                .expect("surface has no 8-bit unorm format");
            config.present_mode = wgpu::PresentMode::Fifo;
            surface.configure(&device, &config);

            Self {
                surface,
                config,
                device,
                queue,
                instance,
                window,
            }
        }

        /// The window is not user-resizable, but a window manager may still resize it
        fn resize(&mut self, size: PhysicalSize<u32>) {
            if size.width == 0 || size.height == 0 {
                return;
            }
            self.config.width = size.width;
            self.config.height = size.height;
            self.surface.configure(&self.device, &self.config);
        }

        /// Returns whether a frame was presented
        fn render(&mut self, background: wgpu::Color) -> bool {
            let frame = match self.surface.get_current_texture() {
                CurrentSurfaceTexture::Success(frame)
                | CurrentSurfaceTexture::Suboptimal(frame) => frame,
                CurrentSurfaceTexture::Timeout | CurrentSurfaceTexture::Occluded => return false,
                CurrentSurfaceTexture::Outdated => {
                    self.surface.configure(&self.device, &self.config);
                    return false;
                }
                CurrentSurfaceTexture::Lost => {
                    self.surface = self
                        .instance
                        .create_surface(self.window.clone())
                        .expect("failed to recreate Vulkan surface");
                    self.surface.configure(&self.device, &self.config);
                    return false;
                }
                CurrentSurfaceTexture::Validation => panic!("validation error acquiring a frame"),
            };

            let view = frame.texture.create_view(&Default::default());
            let mut encoder = self.device.create_command_encoder(&Default::default());
            encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("clear_background"),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &view,
                    depth_slice: None,
                    resolve_target: None,
                    ops: wgpu::Operations {
                        load: wgpu::LoadOp::Clear(background),
                        store: wgpu::StoreOp::Store,
                    },
                })],
                ..Default::default()
            });
            self.queue.submit([encoder.finish()]);
            self.window.pre_present_notify();
            self.queue.present(frame);
            true
        }
    }
}
