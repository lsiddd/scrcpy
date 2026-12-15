#include "screen.h"

// Keep the same struct layouts as the client, then enable test assertions
// even when the client was compiled with NDEBUG.
#undef NDEBUG
#include <assert.h>

static void
on_ended(struct sc_controller *controller, bool error, void *userdata) {
    (void) controller;
    (void) error;
    (void) userdata;
    assert(false);
}

static void
scroll(struct sc_input_manager *im, float delta) {
    SDL_Event event = {
        .wheel = {
            .type = SDL_EVENT_MOUSE_WHEEL,
            .y = delta,
        },
    };
    sc_input_manager_handle_event(im, &event);
}

static void
press(struct sc_input_manager *im, SDL_Keycode key, SDL_Keymod mod,
      bool repeat) {
    SDL_Event event = {
        .key = {
            .type = SDL_EVENT_KEY_DOWN,
            .key = key,
            .mod = mod,
            .repeat = repeat,
        },
    };
    sc_input_manager_handle_event(im, &event);
}

static void
expect_msg(struct sc_controller *controller, enum sc_control_msg_type type) {
    assert(!sc_vecdeque_is_empty(&controller->queue));
    struct sc_control_msg *msg = sc_vecdeque_popref(&controller->queue);
    assert(msg->type == type);
    assert(sc_vecdeque_is_empty(&controller->queue));
}

static void
test_focus_click(struct sc_screen *screen, struct sc_controller *controller) {
    // Click away from the center to check both the offset and the scale.
    screen->window = SDL_CreateWindow("input", 1000, 640, SDL_WINDOW_HIDDEN);
    assert(screen->window);
    screen->frame_size = (struct sc_size) {1920, 1080};
    screen->content_size = screen->frame_size;
    screen->rect = (SDL_FRect) {20, 50, 960, 540};

    SDL_Event click = {
        .button = {
            .type = SDL_EVENT_MOUSE_BUTTON_DOWN,
            .button = SDL_BUTTON_LEFT,
            .x = 260,
            .y = 455,
        },
    };
    sc_input_manager_handle_event(&screen->im, &click);
    assert(!sc_vecdeque_is_empty(&controller->queue));
    struct sc_control_msg *msg = sc_vecdeque_popref(&controller->queue);
    assert(msg->type == SC_CONTROL_MSG_TYPE_CAMERA_FOCUS_AT);
    struct sc_position pos = msg->camera_focus_at.position;
    assert(pos.point.x == 480 && pos.point.y == 810);
    assert(pos.screen_size.width == 1920 && pos.screen_size.height == 1080);
    assert(sc_vecdeque_is_empty(&controller->queue));

    // Just above the frame, in the black border.
    click.button.y = 49;
    sc_input_manager_handle_event(&screen->im, &click);
    assert(sc_vecdeque_is_empty(&controller->queue));

    SDL_DestroyWindow(screen->window);
    screen->window = NULL;
}

int
main(void) {
    if (!SDL_Init(SDL_INIT_VIDEO)) {
        return 1;
    }

    const struct sc_controller_callbacks callbacks = {
        .on_ended = on_ended,
    };
    struct sc_controller controller;
    if (!sc_controller_init(&controller, SC_SOCKET_NONE, &callbacks, NULL)) {
        SDL_Quit();
        return 1;
    }

    struct sc_screen screen = {.video = true};
    struct sc_input_manager *im = &screen.im;
    struct sc_input_manager_params params = {
        .controller = &controller,
        .screen = &screen,
        .camera = true,
        .shortcut_mods = SC_SHORTCUT_MOD_LALT,
    };
    sc_input_manager_init(im, &params);

    scroll(im, 1);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_ZOOM_IN);
    scroll(im, -0.5f);
    assert(sc_vecdeque_is_empty(&controller.queue));
    scroll(im, -0.5f);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_ZOOM_OUT);
    scroll(im, 7);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_ZOOM_IN);
    scroll(im, 0);
    assert(sc_vecdeque_is_empty(&controller.queue));

    test_focus_click(&screen, &controller);

    press(im, SDLK_UP, 0, false);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_FOCUS_NEARER);
    press(im, SDLK_DOWN, 0, true);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_FOCUS_FARTHER);
    press(im, SDLK_UP, SDL_KMOD_LALT, false);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_ZOOM_IN);
    press(im, SDLK_DOWN, SDL_KMOD_LALT, false);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_ZOOM_OUT);
    press(im, SDLK_UP, SDL_KMOD_LSHIFT, false);
    assert(sc_vecdeque_is_empty(&controller.queue));

    SDL_Event reset = {
        .button = {
            .type = SDL_EVENT_MOUSE_BUTTON_DOWN,
            .button = SDL_BUTTON_RIGHT,
        },
    };
    sc_input_manager_handle_event(im, &reset);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_RESET_FOCUS);
    press(im, SDLK_A, 0, false);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_RESET_FOCUS);
    press(im, SDLK_A, 0, true);
    press(im, SDLK_A, SDL_KMOD_LSHIFT, false);
    im->camera_high_speed = true;
    press(im, SDLK_UP, 0, false);
    press(im, SDLK_A, 0, false);
    sc_input_manager_handle_event(im, &reset);
    im->camera_high_speed = false;
    assert(sc_vecdeque_is_empty(&controller.queue));

    screen.paused = true;
    scroll(im, 1);
    press(im, SDLK_A, 0, false);
    screen.paused = false;
    screen.video = false;
    scroll(im, 1);
    press(im, SDLK_A, 0, false);
    screen.video = true;
    im->disconnected = true;
    scroll(im, 1);
    press(im, SDLK_A, 0, false);
    im->disconnected = false;
    im->controller = NULL;
    press(im, SDLK_A, 0, false);
    scroll(im, 1);
    assert(sc_vecdeque_is_empty(&controller.queue));

    sc_controller_destroy(&controller);
    SDL_Quit();
    return 0;
}
