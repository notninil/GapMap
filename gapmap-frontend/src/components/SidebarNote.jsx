import { useEffect, useState } from "react";

const messages = [
  ["Small steps. Real progress.", "A little practice today makes tomorrow a little easier."],
  ["Keep asking why.", "A good question can unlock a tricky idea."],
  ["Try it another way.", "A new example can make a hard idea click."],
  ["Build on what you know.", "Use a familiar idea to tackle a new one."],
  ["Give yourself time.", "Understanding grows with each attempt."],
  ["Make it stick.", "Explain what you learned in your own words."],
  ["One idea at a time.", "Start with the part you can work through."],
  ["Notice the progress.", "Take a moment to see what feels easier."],
  ["Keep exploring.", "Follow a question that makes you curious."],
  ["Learn from a miss.", "An error can show you what to try next."],
  ["Make every insight count.", "Turn classroom patterns into meaningful support."],
];

export default function SidebarNote({ teacher }) {
  const [index, setIndex] = useState(teacher ? messages.length - 1 : 0);

  useEffect(() => {
    const motion = window.matchMedia("(prefers-reduced-motion: reduce)");
    let timer;

    function updateRotation() {
      window.clearInterval(timer);
      if (!motion.matches) {
        timer = window.setInterval(() => {
          setIndex((current) => (current + 1) % messages.length);
        }, 12000);
      }
    }

    updateRotation();
    motion.addEventListener("change", updateRotation);
    return () => {
      window.clearInterval(timer);
      motion.removeEventListener("change", updateRotation);
    };
  }, []);

  const [heading, description] = messages[index];
  return (
    <div className="sidebar-note">
      <span className="tiny-star" aria-hidden="true">✦</span>
      <div className="sidebar-note-message" key={index}>
        <h3>{heading}</h3>
        <p>{description}</p>
      </div>
    </div>
  );
}
