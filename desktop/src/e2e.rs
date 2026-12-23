//! Tests against a running staging server: `YSOCIAL_TEST_SERVER=http://localhost:3100
//! YSOCIAL_TEST_PASSWORD=… cargo test e2e -- --ignored --test-threads 1`. They change its data.

use std::{
    collections::HashSet,
    time::{Duration, Instant},
};

use futures::StreamExt;

use crate::{
    api::Api,
    auth,
    call::{Call, Settings, State, Status},
    dm::{Cursor, Dm, Enrollment, Outgoing},
    live::{Event, Live},
    payload::Payload,
    screen::{self, Capture},
    store::{self, Prefs},
    types::{Kind, User},
};

struct Person {
    user: User,
    dm: Dm,
    device: crate::crypto::LocalDevice,
}

async fn sign_in(persona: &str) -> (User, Dm) {
    let server = std::env::var("YSOCIAL_TEST_SERVER").expect("YSOCIAL_TEST_SERVER is set");
    let password = std::env::var("YSOCIAL_TEST_PASSWORD").expect("YSOCIAL_TEST_PASSWORD is set");
    let api = Api::new(&server, None);
    api.set_token(Some(auth::persona_login(&api, persona, &password).await.unwrap()));
    let user = auth::session(&api).await.unwrap().viewer().unwrap();
    (user, Dm::new(api, store::tests::temporary()))
}

/// Signs in and starts over with a fresh chat identity, so earlier runs don't matter.
async fn person(persona: &str) -> Person {
    let (user, dm) = sign_in(persona).await;
    let device = match dm.enroll(&user.id).await.unwrap() {
        Enrollment::Pending { device, root, .. } | Enrollment::Full { device, root } => {
            dm.reset(&device, &root.id).await.unwrap();
            dm.store.confirm_root(&user.id, &device.keys, None).unwrap();
            dm.store.set_recovery_required(&user.id, true).unwrap();
            device
        }
        Enrollment::RecoverySetup { device } | Enrollment::Ready { device, .. } => device,
        _ => panic!("unexpected enrollment"),
    };
    Person { user, dm, device }
}

async fn chat(a: &Person, b: &Person) -> String {
    let id = a.dm.open(&b.user.handle, &a.device).await.unwrap();
    let context = a.dm.context(&id, &a.device).await.unwrap();
    assert_eq!(context.kind, Kind::Direct);
    if context.invite_status != crate::types::InviteStatus::Accepted {
        send(a, &id, "hello?").await;
        b.dm.respond(&id, &b.device, true).await.unwrap();
    }
    id
}

async fn send(from: &Person, id: &str, text: &str) -> String {
    let message_id = uuid::Uuid::new_v4().to_string();
    let payload = Payload { text: text.into(), ..Payload::default() }.encode();
    let out = Outgoing { id, device: &from.device, peer_id: None, message_id: &message_id, payload: &payload, attachment_id: None, edit: false };
    from.dm.transmit(out).await.unwrap();
    message_id
}

async fn newest(person: &Person, id: &str) -> crate::dm::Message {
    let context = person.dm.context(id, &person.device).await.unwrap();
    let page = person.dm.messages(id, &person.device, None).await.unwrap();
    person.dm.decrypt(id, &person.device, &context, page.messages).await.pop().unwrap()
}

fn runtime() -> tokio::runtime::Runtime {
    tokio::runtime::Runtime::new().unwrap()
}

#[test]
#[ignore]
fn e2e_messages() {
    runtime().block_on(async {
        let (creator, popular) = tokio::join!(person("creator"), person("popular"));
        let id = chat(&creator, &popular).await;
        let (live, mut events) = Live::connect(popular.dm.api.clone());
        assert_eq!(events.next().await, Some(Event::Ready));

        let message = send(&creator, &id, "**hi** 👋").await;
        let arrived = tokio::time::timeout(Duration::from_secs(5), async {
            while let Some(event) = events.next().await {
                if matches!(&event, Event::Conversation { id: changed, .. } if *changed == id) {
                    return;
                }
            }
        });
        arrived.await.expect("the live socket announces the message");
        live.typing(&id);
        let received = newest(&popular, &id).await;
        assert_eq!((received.id.as_str(), received.content.unwrap().text.as_str()), (message.as_str(), "**hi** 👋"));

        popular.dm.react(&id, &message, Some("❤️")).await.unwrap();
        popular.dm.mark_read(&id, &popular.device, std::slice::from_ref(&message)).await.unwrap();
        let payload = Payload { text: "edited".into(), ..Payload::default() }.encode();
        let edit = Outgoing { id: &id, device: &creator.device, peer_id: Some(&popular.user.id), message_id: &message, payload: &payload, attachment_id: None, edit: true };
        creator.dm.transmit(edit).await.unwrap();
        let seen = newest(&creator, &id).await;
        assert!(seen.edited && seen.reactions.len() == 1 && seen.read_by.iter().any(|receipt| receipt.user_id == popular.user.id));

        // A file.
        let attachment = uuid::Uuid::new_v4().to_string();
        let file = crate::crypto::encrypt_file(b"the content of a file", &crate::crypto::file_binding(&id, &attachment)).unwrap();
        creator.dm.upload(&id, &creator.device, &attachment, file.data.clone(), |_| {}).await.unwrap();
        let voice = uuid::Uuid::new_v4().to_string();
        let out = Outgoing { id: &id, device: &creator.device, peer_id: None, message_id: &voice, payload: &Payload { text: "file".into(), ..Payload::default() }.encode(), attachment_id: Some(&attachment), edit: false };
        creator.dm.transmit(out).await.unwrap();
        assert_eq!(popular.dm.download(&id, &attachment).await.unwrap(), file.data);

        let last = popular.dm.messages(&id, &popular.device, None).await.unwrap().messages.last().unwrap().sequence;
        send(&creator, &id, "after").await;
        assert_eq!(popular.dm.messages(&id, &popular.device, Some(Cursor::After(last))).await.unwrap().messages.len(), 1);
        creator.dm.remove(&id, &message).await.unwrap();
        assert!(popular.dm.unread().await.unwrap().unread >= 1);
        popular.dm.read_all(&popular.device).await.unwrap();
        assert_eq!(popular.dm.unread().await.unwrap().unread, 0);
    });
}

#[test]
#[ignore]
fn e2e_second_device_and_recovery() {
    runtime().block_on(async {
        let (creator, popular) = tokio::join!(person("creator"), person("popular"));
        let id = chat(&creator, &popular).await;
        let message = send(&popular, &id, "before the new device").await;

        // Approve a second device by hand; it then gets the older messages.
        let (user, dm) = sign_in("creator").await;
        let Enrollment::Pending { device, code, .. } = dm.enroll(&user.id).await.unwrap() else { panic!("expected a pending device") };
        let own = creator.dm.enroll(&user.id).await.unwrap();
        if let Enrollment::Ready { requests, .. } = &own {
            assert!(requests.iter().any(|(entry, shown)| entry.id() == device.keys.id && *shown == code));
        }
        creator.dm.approve(&creator.device, &device.keys).await.unwrap();
        assert!(creator.dm.backfill(&creator.device, &device.keys, None).await.unwrap() > 0);
        let Enrollment::Confirm { root, expected, .. } = dm.enroll(&user.id).await.unwrap() else { panic!("expected to confirm the account") };
        dm.store.confirm_root(&user.id, &root, expected.as_deref()).unwrap();
        let second = Person { user: user.clone(), dm, device };
        let page = newest(&second, &id).await;
        assert_eq!((page.id.as_str(), page.content.unwrap().text.as_str()), (message.as_str(), "before the new device"));

        // A recovery key does the same without another device.
        let recovery = crate::crypto::LocalDevice::generate(&user.id).unwrap();
        creator.dm.turn_on_recovery(&creator.device, &recovery, None).await.unwrap();
        creator.dm.backfill(&creator.device, &recovery.keys, None).await.unwrap();
        let file = serde_json::to_string(&recovery.export().unwrap()).unwrap();
        let (user, dm) = sign_in("creator").await;
        let Enrollment::Pending { device, .. } = dm.enroll(&user.id).await.unwrap() else { panic!("expected a pending device") };
        dm.restore(&user.id, &device, file).await.unwrap();
        let Enrollment::Confirm { root, expected, .. } = dm.enroll(&user.id).await.unwrap() else { panic!("expected to confirm the account") };
        dm.store.confirm_root(&user.id, &root, expected.as_deref()).unwrap();
        let third = Person { user, dm, device };
        assert_eq!(newest(&third, &id).await.content.unwrap().text, "before the new device");

        creator.dm.revoke(&creator.device, &second.device.keys.id).await.unwrap();
        assert!(matches!(second.dm.enroll(&second.user.id).await.unwrap(), Enrollment::Revoked { .. }));
    });
}

#[test]
#[ignore]
fn e2e_groups() {
    runtime().block_on(async {
        let (creator, popular, admin) = tokio::join!(person("creator"), person("popular"), person("admin"));
        let id = creator.dm.create_group(std::slice::from_ref(&popular.user.handle), Some("Weekend"), &creator.device).await.unwrap();
        popular.dm.respond(&id, &popular.device, true).await.unwrap();
        send(&creator, &id, "welcome").await;
        assert_eq!(newest(&popular, &id).await.content.unwrap().text, "welcome");
        creator.dm.add_members(&id, std::slice::from_ref(&admin.user.handle), &creator.device).await.unwrap();
        admin.dm.respond(&id, &admin.device, true).await.unwrap();
        creator.dm.rename(&id, Some("Week"), &creator.device).await.unwrap();
        let context = admin.dm.context(&id, &admin.device).await.unwrap();
        assert_eq!((context.title().as_str(), context.members.len()), ("Week", 3));
        assert!(newest(&admin, &id).await.is_system());
        creator.dm.make_owner(&id, &popular.user.id, &creator.device).await.unwrap();
        creator.dm.leave(&id, &creator.device).await.unwrap();
        assert!(creator.dm.context(&id, &creator.device).await.is_err());
        assert!(popular.dm.context(&id, &popular.device).await.unwrap().former.iter().any(|user| user.id == creator.user.id));
    });
}

async fn until(call: &Call, what: &str, check: impl Fn(&State) -> bool) -> State {
    let begun = Instant::now();
    loop {
        let state = call.state();
        if check(&state) {
            return state;
        }
        assert!(begun.elapsed() < Duration::from_secs(15), "waiting for {what}: {state:#?}");
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
}

/// Also needs a LiveKit server. `YSOCIAL_TEST_MICROPHONE` picks the microphone, such as
/// `pulseaudio:name.monitor` of a virtual output.
#[test]
#[ignore]
fn e2e_call_with_screen_share() {
    runtime().block_on(async {
        let (creator, popular) = tokio::join!(person("creator"), person("popular"));
        let id = chat(&creator, &popular).await;
        let quiet = Settings { calls: crate::store::Volume { level: 0., muted: true }, input: std::env::var("YSOCIAL_TEST_MICROPHONE").ok(), ..Settings::from(&Prefs::default()) };
        let (first, _updates) = Call::join(creator.dm.clone(), id.clone(), true, quiet.clone());
        until(&first, "the first person", |state| state.status == Status::Live).await;
        let ringing = popular.dm.calls().await.unwrap();
        assert!(ringing.iter().any(|call| call.conversation_id == id && call.my_ring_ms.is_some()));

        let (second, mut updates) = Call::join(popular.dm.clone(), id.clone(), false, quiet);
        until(&second, "both people", |state| state.status == Status::Live && state.people.len() == 2).await;
        until(&first, "both people", |state| state.people.len() == 2).await;
        second.toggle_deafen();
        until(&first, "the deafened badge", |state| state.people.iter().any(|person| !person.local && person.deafened)).await;
        second.toggle_deafen();
        if std::env::var_os("YSOCIAL_TEST_MICROPHONE").is_some() {
            until(&second, "the microphone", |state| state.people.iter().any(|person| !person.local && person.speaking)).await;
        }

        let (changed, _pictures) = futures::channel::mpsc::unbounded();
        first.share(Capture::test_pattern(changed), screen::quality(None), true);
        until(&second, "the stream", |state| state.streams.iter().any(|stream| stream.has_audio && !stream.local)).await;
        second.show(HashSet::from([creator.user.id.clone()]));
        second.watch(&creator.user.id, true);
        until(&first, "the viewer", |state| state.people.iter().any(|person| person.watching.contains(&creator.user.id))).await;
        // The full size arrives once the better layer is forwarded.
        let begun = Instant::now();
        let picture = loop {
            tokio::time::timeout(Duration::from_secs(15), updates.pictures.next()).await.expect("pictures arrive");
            let picture = second.slots().get(&creator.user.id).and_then(|slot| slot.take());
            if let Some(picture) = picture.filter(|picture| picture.width >= 1280) {
                break picture;
            }
            assert!(begun.elapsed() < Duration::from_secs(20), "only small pictures arrive");
        };
        assert_eq!((picture.width, picture.height), (1280, 720));
        let red = picture.data.chunks(4).filter(|pixel| pixel[2] > pixel[0]).count();
        assert!(red > picture.data.len() / 8, "the colours are right");
        let before = second.slots()[&creator.user.id].frames();
        let watching = tokio::time::timeout(Duration::from_secs(3), async {
            while updates.pictures.next().await.is_some() {
                second.slots()[&creator.user.id].take();
            }
        });
        let _ = watching.await;
        let rate = (second.slots()[&creator.user.id].frames() - before) as f32 / 3.;
        println!("{rate} pictures per second");
        assert!(rate > 20.);

        first.stop_sharing();
        until(&second, "the end of the stream", |state| state.streams.is_empty()).await;
        second.leave().await.unwrap();
        until(&first, "being alone", |state| state.people.len() == 1).await;
        first.leave().await.unwrap();
    });
}
